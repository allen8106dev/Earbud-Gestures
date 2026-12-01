# Permissions and privacy

| Access | Requested when | Purpose |
| --- | --- | --- |
| Accessibility | User opens headset controls setup | Filter observable keys; perform explicitly mapped navigation/scrolling actions |
| Notification listener | User opens media setup | Discover external media sessions, never retain notification contents |
| Bluetooth Connect | User starts Bluetooth monitor on Android 12+ | Legitimate connected-device foreground-service prerequisite |
| Media playback foreground service | Manifest | Keep Earbud Gestures' silent media session available for background gesture routing |
| Wake lock | Manifest | Keep the CPU awake only while the silent media session is playing, so screen-off headset events can be handled; releasing the player releases the lock |
| Battery optimization exemption | User initiated from Battery & background settings | Keep screen-off routing available through Doze; this can increase battery use, and Xiaomi/Redmi Autostart remains a separate setting |
| Notifications | User starts monitor on Android 13+ | Visible status and pause/resume |
| Camera | User selects flashlight permission | Torch only; no camera capture or image storage |
| Modify system settings | User opens brightness setup | Assigned brightness actions |
| Do Not Disturb | User opens DND setup | Assigned interruption filter action |
| Vibrate | Manifest | Optional short feedback |
| Receive boot completed | Manifest, opt-in preference | Restore Bluetooth monitor when Android permits |
| Set alarm | Manifest | User-visible timer intent |

No account, network permission, analytics, microphone, contacts, calendar or phone permission is requested. Package visibility is limited to launcher apps and the TTS service query. Imports are bounded to 1 MB, validated before a database transaction, reject conflicting fingerprints and invalid macro references, and disable imported gestures. Intent actions strip grant flags, reject file/content/JavaScript URLs and selectors, and obey exported-activity and lock restrictions. Android remains the final permission boundary.

Exports contain user-entered parameters and should be reviewed before sharing. Device addresses are omitted. App backup is disabled. Logs contain only bounded key diagnostics, never notification bodies or screen text.
