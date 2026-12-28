# SDRP Android SDK Provider

Separate Fabric mod intended to be installed beside Simple Discord Rich Presence on Android ARM64.

It supplies the two missing Java bridge classes to Fabric's mod classpath and exposes the official SDK native libraries as resources:

- `com.discord.socialsdk.DiscordSocialSdkInit`
- `com.discord.socialsdk.AuthenticationClientCallback`
- `libc++_shared.so`
- `libdiscord_partner_sdk.so`

## Private build inputs

This repository does not contain Discord's proprietary SDK binaries. Do not commit or publish them. Use the user's private `idk-wdym134/CraftRelay` repository, branch `build/rpc-alpha4.4-android`, and its two original inputs:

- `rpc-sdk/discord_partner_sdk.aar.part-01`
- `rpc-sdk/discord_partner_sdk.aar.part-02`

The official AAR has no `classes.jar`, so do not simply rename the AAR or assume the Java classes are inside it. The private build pipeline must build the Android bridge against the AAR, extract the SDK Java bytecode from the resulting APK/Dex, convert/filter it into `sdk/discord-social-sdk.jar`, and extract ARM64 native libraries into `sdk/natives/android-arm64/`. Verify the two required class entries and native library architecture before packaging.

Required local layout before running Gradle:

```
sdk/discord-social-sdk.jar
sdk/natives/android-arm64/libc++_shared.so
sdk/natives/android-arm64/libdiscord_partner_sdk.so
```

Build with Java 25 and Gradle:

```sh
./gradlew -p android-sdk-provider clean build
```

The resulting mod is not a standalone RPC implementation. SDRP must use this provider's classpath and resources when initializing the Android native bridge. The provider only addresses SDK class/native packaging; it does not bundle SDRP's own JNI RPC shim.

Keep the repository and generated artifact private and comply with the Discord SDK's applicable terms.


## Automated private build

The repository workflow `.github/workflows/build-android-sdk-provider.yml` builds the Android bridge APK from the pinned private sources, extracts the ARM64 native libraries and the `com.discord.socialsdk` DEX classes, converts those classes to the nested JVM JAR, and packages the Fabric provider.

Before running **Actions → Build Android SDK Provider → Run workflow**, add a repository Actions secret:

- `CRAFTRELAY_READ_TOKEN`: a fine-grained GitHub token with read-only Contents access to the private `idk-wdym134/CraftRelay` repository.

The workflow verifies the original AAR SHA-256 and checks the required classes and native files before uploading `SDRP-Android-SDK-Provider-arm64`. It intentionally does not publish proprietary SDK inputs to the repository. If the bridge build does not contain the expected Java classes in its DEX output, the workflow stops rather than producing a misleading or incomplete mod.
