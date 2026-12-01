# Earbud Gestures

Native, local-first Android headset gesture controller. Kotlin, Compose Material 3, Room, DataStore, Hilt and coroutines. Android 10+; compile/target SDK 37 as supplied by this development environment.

## Run

Open this directory in Android Studio with SDK 37 and JDK 17 available. Run the app configuration, or:

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest --max-workers=2
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`.

Release optimization is enabled. `assembleRelease` creates an unsigned APK; sign with your own protected production key before distribution. No signing secrets are included. Branding is centralized in `res/values/strings.xml` and the Compose theme.

## Use

Create a profile, open it, and select Add gesture. Earbud Gestures records Android media commands as a sequence and opens the action picker immediately. Choosing a ready action saves it automatically with an action-based name and enables the controller for that profile. Actions needing parameters or access open their setup first; names are optional. Existing gestures can still use contextual inputs or custom actions. Earbud Gestures matches the signal, resolves the saved input against the active player's current state, and dispatches the resulting action. For example, Forward seeks while supported playback is running and skips to the next track while paused. Specific actions from the full action library remain available as a custom input. A held button is marked when Android supplies enough timing or repeat information. Saving a mapping activates its profile and turns on the controller. Test recognition independently from testing the input. Imported mappings start disabled for review.

Enable accessibility access in Settings for dependable headset key capture; Android may otherwise route headset buttons to the active player. Enable media access to control another player's session. Add/edit recording temporarily plays a silent WAV through Earbud Gestures' active MediaSession so Android is more likely to route headset buttons to the recorder. Capture ends after 900 ms of silence or a 10-second limit. Gesture Lab can use the same probe. Android and earbud firmware still determine which commands arrive.

Profiles and macros can be exported/imported through the system document picker. Exports omit device addresses but include configured text, URLs, package names and other action parameters. Review before sharing. Diagnostics remain in a bounded memory buffer until explicitly copied.

## Implementation status

This is a functioning implementation under development, not a claim that the entire master specification is complete or production-certified. Implemented paths include profile CRUD/duplication/priority, recording, normalized edge matching, conflict checks, action favorites and recents, custom accent, action registry, system/media actions, bounded macros, persistence, transfer, settings, optional services and diagnostics. See [architecture](docs/ARCHITECTURE.md), [capabilities](docs/CAPABILITIES.md), [permissions](docs/PERMISSIONS.md), and [testing](docs/TESTING.md) for exact boundaries.

Physical headset routing, OEM background behavior and locked-screen compatibility must be validated on actual devices. An emulator can validate persistence, navigation and injected key delivery but cannot establish headset compatibility.
