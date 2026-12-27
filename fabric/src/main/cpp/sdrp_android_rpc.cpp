#include <jni.h>
#include <android/log.h>
#define DISCORDPP_IMPLEMENTATION
#include <discordpp.h>

#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <utility>

namespace {
constexpr const char* TAG = "SDRPAndroidRPC";

struct Update {
    std::string details;
    std::string state;
    int64_t started;
};

std::mutex mutex_;
std::condition_variable wake_;
std::deque<Update> queue_;
std::thread worker_;
bool running_ = false;
bool stopping_ = false;

std::string fromJava(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

void run(uint64_t applicationId) {
    try {
        auto client = std::make_unique<discordpp::Client>();
        // Android direct Rich Presence is unauthenticated; deliberately do not call Connect().
        client->SetApplicationId(applicationId);
        __android_log_print(ANDROID_LOG_INFO, TAG, "Discord Android RPC native client initialized");

        bool stop = false;
        while (!stop) {
            std::deque<Update> pending;
            {
                std::unique_lock<std::mutex> lock(mutex_);
                wake_.wait_for(lock, std::chrono::milliseconds(40),
                    [] { return stopping_ || !queue_.empty(); });
                pending.swap(queue_);
                stop = stopping_;
            }

            for (const auto& item : pending) {
                discordpp::Activity activity;
                activity.SetType(discordpp::ActivityTypes::Playing);
                activity.SetDetails(item.details);
                activity.SetState(item.state);
                if (item.started > 0) {
                    discordpp::ActivityTimestamps timestamps;
                    timestamps.SetStart(static_cast<uint64_t>(item.started) * 1000);
                    activity.SetTimestamps(timestamps);
                }
                client->UpdateRichPresence(std::move(activity),
                    [](discordpp::ClientResult result) {
                        if (!result.Successful()) {
                            __android_log_print(ANDROID_LOG_WARN, TAG, "Discord presence update failed");
                        }
                    });
            }
            discordpp::RunCallbacks();
        }

        client->ClearRichPresence();
        for (int i = 0; i < 12; ++i) {
            discordpp::RunCallbacks();
            std::this_thread::sleep_for(std::chrono::milliseconds(20));
        }
        __android_log_print(ANDROID_LOG_INFO, TAG, "Discord Android RPC stopped");
    } catch (...) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "Discord Social SDK worker failed");
    }

    {
        std::lock_guard<std::mutex> lock(mutex_);
        running_ = false;
        stopping_ = false;
        queue_.clear();
    }
}

void stopWorker() {
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!worker_.joinable()) return;
        stopping_ = true;
    }
    wake_.notify_all();
    worker_.join();
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_sunekaer_sdrp_discord_AndroidNativeBridge_nativeStart(
    JNIEnv*, jclass, jlong applicationId) {
    if (applicationId <= 0) return JNI_FALSE;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (running_) return JNI_TRUE;
    }
    stopWorker();
    {
        std::lock_guard<std::mutex> lock(mutex_);
        stopping_ = false;
        running_ = true;
    }
    try {
        worker_ = std::thread(run, static_cast<uint64_t>(applicationId));
        return JNI_TRUE;
    } catch (...) {
        std::lock_guard<std::mutex> lock(mutex_);
        running_ = false;
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_sunekaer_sdrp_discord_AndroidNativeBridge_nativeUpdate(
    JNIEnv* env, jclass, jstring details, jstring state, jlong started) {
    Update item{fromJava(env, details), fromJava(env, state), static_cast<int64_t>(started)};
    if (item.details.size() > 128) item.details.resize(128);
    if (item.state.size() > 128) item.state.resize(128);
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!running_ || stopping_) return;
        if (!queue_.empty()) queue_.clear();
        queue_.push_back(std::move(item));
    }
    wake_.notify_one();
}

extern "C" JNIEXPORT void JNICALL
Java_com_sunekaer_sdrp_discord_AndroidNativeBridge_nativeStop(JNIEnv*, jclass) {
    stopWorker();
}
