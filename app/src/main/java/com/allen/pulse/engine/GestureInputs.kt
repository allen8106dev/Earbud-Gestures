package com.allen.pulse.engine

/** High-level choices saved for a gesture, separate from the physical signal and action executor. */
data class GestureInputChoice(val id: String, val name: String, val description: String)

data class PlaybackContext(val playing: Boolean, val canSeek: Boolean)
data class ResolvedGestureAction(val action: String, val parameter: String = "")

object GestureInputs {
    const val CUSTOM_ACTION = "CUSTOM_ACTION"
    const val SELECT = "SELECT"
    const val FORWARD = "FORWARD"
    const val BACK = "BACK"
    const val VOLUME_UP = "VOLUME_UP"
    const val VOLUME_DOWN = "VOLUME_DOWN"
    const val PLAY = "PLAY"
    const val PAUSE = "PAUSE"
    const val NEXT_TRACK = "NEXT_TRACK"
    const val PREVIOUS_TRACK = "PREVIOUS_TRACK"
    const val STOP = "STOP"

    val choices = listOf(
        GestureInputChoice(SELECT, "Select", "Play when paused; pause while playing."),
        GestureInputChoice(FORWARD, "Forward", "Seek 15 seconds while playing; go to the next track while paused or when seeking is unavailable."),
        GestureInputChoice(BACK, "Back", "Seek back 15 seconds while playing; go to the previous track while paused or when seeking is unavailable."),
        GestureInputChoice(VOLUME_UP, "Volume up", "Increase media volume."),
        GestureInputChoice(VOLUME_DOWN, "Volume down", "Decrease media volume."),
        GestureInputChoice(PLAY, "Play", "Start media playback."),
        GestureInputChoice(PAUSE, "Pause", "Pause media playback."),
        GestureInputChoice(NEXT_TRACK, "Next track", "Skip to the next track."),
        GestureInputChoice(PREVIOUS_TRACK, "Previous track", "Skip to the previous track."),
        GestureInputChoice(STOP, "Stop playback", "Stop media playback."),
        GestureInputChoice(CUSTOM_ACTION, "Specific action…", "Choose any action from the Earbud Gestures action library.")
    )

    fun name(id: String): String = choices.firstOrNull { it.id == id }?.name ?: "Choose an input"
    fun isValid(id: String): Boolean = choices.any { it.id == id }

    /** Converts legacy assignments when upgrading a profile or importing a v1 profile file. */
    fun fromLegacyAction(action: String): String = when (action) {
        "media.toggle" -> SELECT
        "media.next" -> NEXT_TRACK
        "media.previous" -> PREVIOUS_TRACK
        "media.play" -> PLAY
        "media.pause" -> PAUSE
        "media.stop" -> STOP
        "volume.up" -> VOLUME_UP
        "volume.down" -> VOLUME_DOWN
        else -> CUSTOM_ACTION
    }

    /** Resolves high-level input against the selected player's current playback state. */
    fun resolve(id: String, context: PlaybackContext): ResolvedGestureAction? = when (id) {
        SELECT -> ResolvedGestureAction(if (context.playing) "media.pause" else "media.play")
        FORWARD -> if (context.playing && context.canSeek) ResolvedGestureAction("media.forward15") else ResolvedGestureAction("media.next")
        BACK -> if (context.playing && context.canSeek) ResolvedGestureAction("media.back15") else ResolvedGestureAction("media.previous")
        VOLUME_UP -> ResolvedGestureAction("volume.up")
        VOLUME_DOWN -> ResolvedGestureAction("volume.down")
        PLAY -> ResolvedGestureAction("media.play")
        PAUSE -> ResolvedGestureAction("media.pause")
        NEXT_TRACK -> ResolvedGestureAction("media.next")
        PREVIOUS_TRACK -> ResolvedGestureAction("media.previous")
        STOP -> ResolvedGestureAction("media.stop")
        CUSTOM_ACTION -> null
        else -> null
    }
}
