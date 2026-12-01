# Validation results — 2026-12-01

Build host: Windows, JDK 17, Android SDK 37. Emulator: Android 16 / API 36, x86_64. Physical phone: Xiaomi M2101K7BI.

- `testDebugUnitTest`: 23 tests passed.
- Emulator instrumentation: 6 tests passed, including Room persistence/cascade behavior, the v1→v2 profile migration, profile transfer validation, UI navigation/profile creation and Activity key-event capture.
- Debug and release lint: 0 errors, 23 warnings each.
- Debug and release APK builds completed. The release APK is unsigned and requires the owner’s signing key before distribution.
- The final debug APK was installed on the connected Xiaomi phone; Android confirmed the installed package path after the update.

Physical earbud compatibility, locked-screen behavior, OEM idle policies, reboot restoration and media-player behavior have not been validated on hardware. Emulator key injection does not establish headset compatibility or universal media-button capture.

The emulator’s software-rendered cold start was previously measured at roughly 9–13 seconds while Gradle was compiling. This was resource-contended and is not representative of smoothness or performance on a phone. No performance target is claimed achieved.
