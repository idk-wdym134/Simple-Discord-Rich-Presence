package com.sunekaer.sdrp.discord;

import com.jagrosh.discordipc.entities.RichPresence;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/** Loads the official Discord Social SDK native Android RPC bridge. */
final class AndroidNativeBridge {
    private static boolean loaded;
    private static boolean started;

    private AndroidNativeBridge() {}

    static boolean isAndroidRuntime() {
        String vm = System.getProperty("java.vm.name", "").toLowerCase(Locale.ROOT);
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        return System.getenv("ANDROID_ROOT") != null
                || System.getenv("ANDROID_DATA") != null
                || vm.contains("dalvik")
                || vm.contains("art")
                || os.contains("android");
    }

    static synchronized boolean start(long applicationId) {
        if (applicationId <= 0) throw new IllegalArgumentException("Discord Application ID must be positive");
        load();
        if (started) return true;
        started = nativeStart(applicationId);
        return started;
    }

    static void update(RichPresence presence) {
        if (!started || presence == null) return;
        JsonObject json = JsonParser.parseString(presence.toJson().toString()).getAsJsonObject();
        String details = json.has("details") && !json.get("details").isJsonNull()
                ? json.get("details").getAsString() : "";
        String state = json.has("state") && !json.get("state").isJsonNull()
                ? json.get("state").getAsString() : "";
        JsonObject timestamps = json.has("timestamps") && json.get("timestamps").isJsonObject()
                ? json.getAsJsonObject("timestamps") : null;
        long startedAt = timestamps != null && timestamps.has("start") && !timestamps.get("start").isJsonNull()
                ? timestamps.get("start").getAsLong() : 0L;
        nativeUpdate(details, state, startedAt);
    }

    static synchronized void stop() {
        if (!started) return;
        try {
            nativeStop();
        } finally {
            started = false;
        }
    }

    private static synchronized void load() {
        if (loaded) return;
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (!arch.contains("aarch64") && !arch.contains("arm64")) {
            throw new IllegalStateException("Discord Android RPC currently requires ARM64; detected " + arch);
        }

        // Minecraft resolves this relative path from the active game directory.\n        Path directory = Path.of("config", "sdrp", "natives", "android-arm64");
        try {
            Files.createDirectories(directory);
            extract(directory, "libc++_shared.so");
            extract(directory, "libdiscord_partner_sdk.so");
            extract(directory, "libsdrp_android_rpc.so");
            System.load(directory.resolve("libc++_shared.so").toAbsolutePath().toString());
            System.load(directory.resolve("libdiscord_partner_sdk.so").toAbsolutePath().toString());
            System.load(directory.resolve("libsdrp_android_rpc.so").toAbsolutePath().toString());
            loaded = true;
        } catch (IOException | UnsatisfiedLinkError error) {
            throw new IllegalStateException("Could not load Discord Social SDK Android ARM64 libraries", error);
        }
    }

    private static void extract(Path directory, String file) throws IOException {
        Path target = directory.resolve(file);
        try (InputStream input = AndroidNativeBridge.class.getResourceAsStream(
                "/natives/android-arm64/" + file)) {
            if (input == null) throw new IOException("Missing native resource: " + file);
            Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static native boolean nativeStart(long applicationId);
    private static native void nativeUpdate(String details, String state, long startedEpochSeconds);
    private static native void nativeStop();
}
