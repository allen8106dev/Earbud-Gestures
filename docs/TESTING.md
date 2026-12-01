# Validation and physical-device test plan

## Automated checks

- Pure Kotlin gesture tests: single/double/triple command sequences, timing normalization, long press/repeat recovery, overlapping-command normalization, prefix wait/timeout, duplicate suppression across capture routes, incomplete sequence, cancellation, PLAY/PAUSE normalization, legacy fingerprint conversion and slow recorded sequences replayed at the same pace.
- Action registry tests: unique identifiers, parameter bounds, unsupported capability reasons.
- Macro runner tests: failure policy, conditions, pre-execution recursion rejection, cancellation and step limits.
- Instrumentation: Room create/copy/delete/reopen; profile transfer validation and privacy; Compose launch/navigation/profile creation and record ? action picker ? automatic save ? injected gesture dispatch.

Reports: `app/build/reports/tests/testDebugUnitTest`, `app/build/reports/lint-results-debug.html`. Instrumentation output is recorded separately when executed. The v1→v2 Room migration is tested against a version 1 database fixture, including preservation of a profile and the new 450 ms sequence default.

## Physical test matrix (not executed)

For each Bluetooth earbud, Bluetooth headphone, one-button wired headset, multi-button wired headset and USB-C accessory:

1. Record manufacturer, model, firmware, phone model, Android build and input mechanism.
2. In Gesture Lab record single, double, triple, quadruple, long and overlapping-button sequences where observable. Repeat each at least ten times and compare fingerprints.
3. Map single/double to different benign actions. Confirm single waits only when a longer prefix exists, each action runs once, and unmapped controls retain native behavior where possible.
4. Repeat with Spotify, YouTube Music, VLC and a local player (where installed), while playing and paused. Record actual session actions and capture sources.
5. Repeat with Earbud Gestures in the foreground, another app foreground, screen off, secure lock, battery saver and normal idle. Never infer success from emulator injection.
6. Disconnect/reconnect, attach two devices, manually switch profiles mid-gesture, revoke permissions, force-stop/reopen, kill/recreate the process and reboot with restoration enabled/disabled.
7. Verify incoming calls do not trigger unintended mappings. Check safe-volume behavior, audio focus and normal playback interruption.
8. Test failed action and cancelled macro paths; no recursive macro or duplicate dispatch. Confirm UI reports blocked/unavailable actions accurately.
9. Export/import profiles and macros, inspect sensitive parameters, test corrupted/oversized imports, duplicate mappings and unavailable integrations.
10. Profile CPU/idle wakeups, frame timing and dispatch latency with Android Studio tools on physical hardware. No numerical performance target is claimed achieved without measurement.

Record each combination as passed, failed, unavailable or untested with evidence and logs. No physical-device result is currently claimed.
