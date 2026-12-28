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
        verifyAndroidSdkJavaBridge();
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (!arch.contains("aarch64") && !arch.contains("arm64")) {
            throw new IllegalStateException("Discord Android RPC currently requires ARM64; detected " + arch);
        }

        try {
            // Android's runtime sets java.io.tmpdir to the app-private cache directory.
            // Native libraries loaded from shared/external storage are rejected by Android's
            // linker namespace, so never fall back to the Minecraft instance/config directory.
            Path directory = nativeDirectory();
            extract(directory, "libc++_shared.so");
            extract(directory, "libdiscord_partner_sdk.so");
            extract(directory, "libsdrp_android_rpc.so");

            // Load dependencies before the JNI bridge.
            System.load(directory.resolve("libc++_shared.so").toString());
            System.load(directory.resolve("libdiscord_partner_sdk.so").toString());
            System.load(directory.resolve("libsdrp_android_rpc.so").toString());
            loaded = true;
        } catch (IOException | UnsatisfiedLinkError | SecurityException error) {
            throw new IllegalStateException("Could not load Discord Social SDK Android ARM64 libraries", error);
        }
    }


    /**
     * The Discord Android SDK's JNI_OnLoad resolves Android SDK bridge classes through
     * the loading application's classloader. Minecraft's launcher process does not
     * automatically inherit classes from the separately installed Discord app.
     *
     * Check this before System.load(): some SDK builds crash the host JVM from
     * JNI_OnLoad when these classes are absent instead of returning a normal JNI error.
     */
    private static void verifyAndroidSdkJavaBridge() {
        String[] requiredClasses = {
                "com.discord.MainApplication",
                "com.discord.socialsdk.DiscordSocialSdkInit",
                "com.discord.socialsdk.AuthenticationClientCallback"
        };
        ClassLoader loader = AndroidNativeBridge.class.getClassLoader();
        for (String className : requiredClasses) {
            try {
                Class.forName(className, false, loader);
            } catch (ClassNotFoundException | LinkageError error) {
                throw new IllegalStateException(
                        "Discord Android SDK bridge is unavailable in the Minecraft classloader; "
                                + "refusing to load native SDK to prevent a JVM crash. Missing: " + className,
                        error
                );
            }
        }
    }

    private static Path nativeDirectory() throws IOException {
        String javaTemp = System.getProperty("java.io.tmpdir", "");
        String envTemp = System.getenv("TMPDIR");
        String[] candidates = {javaTemp, envTemp};
        IOException lastFailure = null;

        for (String candidate : candidates) {
            if (candidate == null || candidate.isBlank()) continue;
            try {
                Path base = Path.of(candidate).toAbsolutePath().normalize();
                if (!Files.isDirectory(base) || !Files.isWritable(base)) continue;

                Path realBase = base.toRealPath();
                if (!isLinkerAccessible(realBase)) continue;

                Path directory = realBase.resolve("sdrp/natives/android-arm64");
                Files.createDirectories(directory);
                Path realDirectory = directory.toRealPath();
                if (!isLinkerAccessible(realDirectory) || !Files.isWritable(realDirectory)) {
                    throw new IOException("Android native cache is outside an app-private linker path: " + realDirectory);
                }
                return realDirectory;
            } catch (IOException | SecurityException error) {
                lastFailure = error instanceof IOException
                        ? (IOException) error
                        : new IOException("Cannot access Android app-private temporary directory: " + candidate, error);
            }
        }

        throw new IOException(
                "No writable app-private Android cache directory is available; refusing shared/external storage. "
                        + "java.io.tmpdir=" + javaTemp + ", TMPDIR=" + envTemp,
                lastFailure
        );
    }

    private static boolean isLinkerAccessible(Path path) {
        String value = path.toString();
        return value.equals("/data") || value.startsWith("/data/")
                || value.equals("/mnt/expand") || value.startsWith("/mnt/expand/");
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
