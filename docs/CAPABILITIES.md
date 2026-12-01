# Capability matrix and known gaps

Capabilities are evaluated again at execution. An action appearing in the library does not establish device compatibility. Requests to another app are reported as requests, never confirmed remote success.

| Category | Implemented | Boundary |
| --- | --- | --- |
| Gesture inputs | Activity keys, accessibility key filtering, active MediaSession with temporary silent playback, media-button target monitoring and priority refresh while routing | Hardware/Android routing may expose none of a physical gesture; some AVRCP commands may bypass app-level routing |
| Recognition | Confirmed command sequences, repeated clicks, normalized short/long presses, chord-order normalization, PLAY/PAUSE toggle normalization, duplicate identity filtering, prefix delay and assigned hold-action repeat until key-up | Toggle and app-internal actions remain one-shot |
| Profiles | Create, edit, enable, duplicate, delete, priority ordering, manual activation, single-device connection switching, transfer | No custom icons; ambiguous multiple-device active route stays manual; wired identity is often unavailable |
| Media | Play, pause, toggle, next, previous, stop, restart, relative/absolute seeking, speed, title/artist/position/remaining speech | Requires authorized external session and advertised capability; speed capability API requires Android 12+; no player-specific playlists/shuffle/favorites |
| Audio | Media up/down/mute/restore, percent levels, call/ring/notification/alarm levels, volume speech | Subject to safe-volume and DND policy; no arbitrary Bluetooth output switching or vendor ANC integration |
| Device | Flashlight, brightness/manual/auto, DND, settings panels, battery/time/date/charging speech | Torch permission/hardware; special access required for brightness and DND; API requests may be refused by OS |
| Accessibility | Home/back/recents/notifications/quick settings/lock/screenshot/power, scroll, focused input activation | User-enabled service; screen-specific support; locked-screen restrictions apply |
| Applications | Launcher package, URL/deep link, validated activity intent, assistant/dialer/messaging/calendar/recorder/notes, destination maps, timer intents | Requires Earbud Gestures visible and unlocked; target app must exist and expose the requested activity |
| Voice | Custom text, repeat, stop, rate, foreground clipboard, connected-device announcement | TTS engine must initialize; no secret recording or inaccessible clipboard reads |
| Overrides | Media-session package-specific gesture overrides | No foreground-app/usage-access tracking; reader app overrides outside media sessions are not implemented |
| Macros | Saved reusable steps, delays, reorder buttons, conditions, stop/continue failure, test saved macro, cancellation | No nested macros; no drag reordering; conditions cover lock/media/device presence, not calls/battery/app selectors |
| Background | System-managed accessibility; sticky foreground routing service that survives task removal and restores its mode after process recreation; partial CPU wake locks while routing is active; user-initiated battery-optimization exemption; opt-in boot restoration | Force-stop disables delivery until the user reopens Earbud Gestures; Android media-session selection and OEM power policies can still limit physical-key delivery; Xiaomi/Redmi Autostart must be enabled separately |
| Diagnostics | Actual local keys/source/device/repeat/timestamps, duplicate count, fingerprint, media capability bitmask, guided test prompts, copy log | No persisted compatibility report, automated physical pass/fail, or performance benchmark claim |

## Features still requiring implementation

Full active-route resolution and Bluetooth identity UI; hold-while-pressed actions; feedback per profile; drag ordering; app-specific foreground overrides outside active media sessions; complete permission-health aggregation; persistent compatibility-result history; broader integration-specific actions (telecom, calendar event reading, notification speech, Tasker/MacroDroid, navigation instructions); stopwatch/voice-note lifecycle; complete gesture/action failure injection tests and performance profiling.

These are not presented as working features. Several are feasible with additional work; others require explicit supported integrations or roles. Unsupported integrations in the action library include their reason. The current implementation does not satisfy every item of the master specification and is not yet certified for production use.

## Android input constraints

Android selects a media session for media-button dispatch. While the controller is enabled for an active profile, Earbud Gestures keeps its silent session alive in a foreground media-playback service, watches Android's selected media-key session, and briefly refreshes its silent audio track when another player takes the media-button target. This asks Android to route the next media-key events through Earbud Gestures; unmatched events are forwarded to the external active player. Accessibility filters observable key events when available. Firmware can still bypass app routing or collapse physical taps into one semantic command. See Android's [media-button routing documentation](https://developer.android.com/media/legacy/media-buttons), [MediaSession reference](https://developer.android.com/reference/android/media/session/MediaSession), and [foreground-service type requirements](https://developer.android.com/develop/background-work/services/fgs/service-types).

Once Earbud Gestures consumes a potential mapped sequence, failed recognition is replayed to an available authorized media session; exact system behavior cannot be restored universally. Gesture Lab can still start a temporary probe for diagnostics when background routing is inactive.
