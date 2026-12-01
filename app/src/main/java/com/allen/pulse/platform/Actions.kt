package com.allen.pulse.platform

import android.app.*
import android.content.*
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.session.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.KeyEvent
import android.accessibilityservice.AccessibilityService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import java.text.DateFormat
import java.util.Date

data class ActionSpec(val id: String,val name: String,val category: String,val parameter: String="",
    val unlocked: Boolean=false,val requirement: String="",val unsupported: String="")
object ActionRegistry {
    val all: List<ActionSpec> = buildList {
        listOf("play" to "Play","pause" to "Pause","toggle" to "Play / pause","next" to "Next track",
            "previous" to "Previous track","stop" to "Stop playback","restart" to "Restart track",
            "title" to "Announce song title","artist" to "Announce artist","position" to "Announce playback position",
            "remaining" to "Announce remaining duration").forEach { (id,n) -> add(ActionSpec("media.$id",n,"Media",requirement="media")) }
        listOf(5,10,15,30).forEach { seconds ->
            add(ActionSpec("media.forward$seconds","Forward $seconds seconds","Media",requirement="media"))
            add(ActionSpec("media.back$seconds","Back $seconds seconds","Media",requirement="media"))
        }
        add(ActionSpec("media.seek","Seek relative","Media","Seconds (negative goes back)",requirement="media"))
        add(ActionSpec("media.open","Open current media app","Media",requirement="media",unlocked=true))
        add(ActionSpec("media.timestamp","Seek to timestamp","Media","Seconds",requirement="media"))
        add(ActionSpec("media.speed","Set playback speed","Media","Speed, e.g. 1.25",requirement="media"))
        listOf("up" to "Increase media volume","down" to "Decrease media volume","mute" to "Toggle media mute",
            "restore" to "Restore volume","announce" to "Announce volume").forEach { (id,n) -> add(ActionSpec("volume.$id",n,"Audio")) }
        add(ActionSpec("volume.set","Set media volume","Audio","Percent: 0–100"))
        listOf("alarm","ring","notification","call").forEach { stream ->
            add(ActionSpec("volume.$stream","Set $stream volume","Audio","Percent: 0–100")) }
        listOf("home" to "Home","back" to "Back","recents" to "Recent applications","notifications" to "Notification panel",
            "quick" to "Quick settings","lock" to "Lock screen","screenshot" to "Take screenshot","power" to "Power menu",
            "scrollUp" to "Scroll up","scrollDown" to "Scroll down","click" to "Activate focused element").forEach { (id,n) ->
            add(ActionSpec("access.$id",n,"Device",unlocked=id!="lock",requirement="access")) }
        listOf("focusNext" to "Next supported UI element","focusPrevious" to "Previous supported UI element").forEach { (id,n) -> add(ActionSpec("access.$id",n,"Device",unlocked=true,requirement="access")) }
        add(ActionSpec("access.pageUp","Page up","Device",requirement="access")); add(ActionSpec("access.pageDown","Page down","Device",requirement="access"))
        listOf("wifi" to "Wi-Fi controls","bluetooth" to "Bluetooth controls","data" to "Mobile data settings",
            "airplane" to "Airplane mode settings").forEach { (id,n) -> add(ActionSpec("settings.$id",n,"Device",unlocked=true)) }
        add(ActionSpec("device.brightness","Set brightness","Device","Percent: 0–100",requirement="settings"))
        add(ActionSpec("device.dnd","Toggle Do Not Disturb","Device",requirement="dnd"))
        listOf("toggle" to "Toggle flashlight","on" to "Flashlight on","off" to "Flashlight off").forEach { (id,n) -> add(ActionSpec("torch.$id",n,"Device",requirement="camera")) }
        add(ActionSpec("device.brightnessAuto","Automatic brightness","Device",requirement="settings"))
        add(ActionSpec("device.brightnessManual","Manual brightness","Device",requirement="settings"))
        add(ActionSpec("speak.charging","Announce charging status","Voice"))
        add(ActionSpec("speak.device","Announce connected audio device","Voice"))
        add(ActionSpec("speak.rate","Set speech speed","Voice","Speed: 0.25–4"))
        add(ActionSpec("speak.clipboard","Read clipboard aloud","Voice",unlocked=true))
        add(ActionSpec("open.contact","Open contact or call confirmation","Applications","Telephone number",true))
        add(ActionSpec("open.timers","Open timers","Productivity",unlocked=true))
        listOf("battery" to "Announce battery","time" to "Announce time","date" to "Announce date").forEach { (id,n) -> add(ActionSpec("speak.$id",n,"Voice")) }
        add(ActionSpec("speak.text","Speak text","Voice","Text to speak"))
        add(ActionSpec("speak.stop","Stop speaking","Voice")); add(ActionSpec("speak.repeat","Repeat spoken text","Voice"))
        add(ActionSpec("app.launch","Launch application","Applications","Package name",true))
        add(ActionSpec("app.url","Open URL or deep link","Applications","URL",true))
        add(ActionSpec("app.intent","Send exported activity intent","Applications","Intent URI",true))
        listOf("assistant" to "Voice assistant","dialer" to "Open dialer","messages" to "Open messaging",
            "calendar" to "Open calendar","recorder" to "Open voice recorder","notes" to "Open notes").forEach { (id,n) -> add(ActionSpec("open.$id",n,"Applications",unlocked=true)) }
        add(ActionSpec("open.navigation","Navigate to destination","Navigation","Latitude,longitude or address",true))
        add(ActionSpec("open.timer","Start timer","Productivity","Seconds",true))
        add(ActionSpec("internal.none","No action","Earbud Gestures")); add(ActionSpec("internal.pass","Pass through original command","Earbud Gestures"))
        add(ActionSpec("internal.next","Next profile","Earbud Gestures")); add(ActionSpec("internal.previous","Previous profile","Earbud Gestures"))
        add(ActionSpec("internal.pause","Pause controller","Earbud Gestures")); add(ActionSpec("internal.profile","Announce profile","Earbud Gestures"))
        add(ActionSpec("internal.repeat","Repeat last action","Earbud Gestures"))
        add(ActionSpec("internal.voice","Toggle voice feedback","Earbud Gestures")); add(ActionSpec("internal.haptic","Toggle haptic feedback","Earbud Gestures"))
        add(ActionSpec("internal.activate","Activate profile","Earbud Gestures","Profile ID"))
        // Visible limitations, never successful no-ops.
        listOf("Answer / reject calls" to "Requires an authorized default dialer integration.",
            "Earbud ANC and transparency" to "Requires a documented device integration.",
            "Read notifications aloud" to "Notification content processing is not enabled in this build.",
            "Shuffle, repeat and favorite" to "Requires player-specific custom action integration.",
            "Navigation instruction" to "Requires an authorized navigation integration.",
            "Background voice recording" to "Requires a separate microphone recording flow.",
            "Tasker / MacroDroid" to "Requires an installed, explicitly configured integration.").forEachIndexed { i,(n,r) ->
            add(ActionSpec("unavailable.$i",n,"Integrations",unsupported=r)) }
    }
    fun find(id: String) = all.firstOrNull { it.id==id }
    fun validate(spec: ActionSpec,p: String): Boolean = when {
        spec.parameter.isEmpty() -> true
        spec.id.startsWith("volume.") || spec.id=="device.brightness" -> p.toIntOrNull() in 0..100
        spec.id=="media.speed" || spec.id=="speak.rate" -> p.toFloatOrNull()?.let { it in 0.25f..4f }==true
        spec.id=="media.seek" -> p.toLongOrNull()?.let { it in -86400..86400 }==true
        spec.id=="media.timestamp" || spec.id=="open.timer" -> p.toLongOrNull()?.let { it in 0..86400 }==true
        spec.id=="internal.activate" -> p.toLongOrNull()?.let { it>0 }==true
        else -> p.isNotBlank() && p.length<=2000
    }
}
data class Execution(val success: Boolean,val message: String)

@Singleton class ActionExecutor @Inject constructor(@ApplicationContext private val context: Context) {
    private val audio=context.getSystemService(AudioManager::class.java)
    private var savedVolume: Int?=null
    private val camera=context.getSystemService(CameraManager::class.java)
    private val torchStates=mutableMapOf<String,Boolean>()
    private var ttsReady=false
    private var lastSpeech=""
    private val speech=TextToSpeech(context) { ttsReady=it==TextToSpeech.SUCCESS }
    init { camera.registerTorchCallback(object: CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String,enabled: Boolean) { torchStates[cameraId]=enabled }
        override fun onTorchModeUnavailable(cameraId: String) { torchStates.remove(cameraId) }
    },Handler(Looper.getMainLooper())) }
    val locked get()=context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
    fun sessions(): List<MediaController> = try {
        context.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(context,PulseNotificationListener::class.java))
            .filter { it.packageName!=context.packageName }.sortedByDescending { it.playbackState?.state==PlaybackState.STATE_PLAYING }
    } catch (_: SecurityException) { emptyList() }
    fun availability(spec: ActionSpec,mediaPackage: String?=null): String? {
        if (spec.unsupported.isNotEmpty()) return spec.unsupported
        if (spec.id=="media.speed" && Build.VERSION.SDK_INT<31) return "Playback speed capability requires Android 12."
        if (spec.unlocked && locked) return "Unlock phone to continue."
        return when(spec.requirement) {
            "access" -> if (PulseAccessibility.instance==null) "Enable accessibility controls." else null
            "media" -> {
                val player=mediaSession(mediaPackage)
                if(player==null) "Enable media access and open a media player."
                else {
                    val state=player.playbackState
                    val required=mediaRequirement(spec.id.removePrefix("media."),state?.state==PlaybackState.STATE_PLAYING)
                    if(state==null) "Playback state unavailable." else if(required!=0L && state.actions and required==0L) "Player does not support this action." else null
                }
            }
            "settings" -> if (!Settings.System.canWrite(context)) "Allow system settings access." else null
            "dnd" -> if (!context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted) "Allow Do Not Disturb access." else null
            "camera" -> if(context.checkSelfPermission(android.Manifest.permission.CAMERA)!=android.content.pm.PackageManager.PERMISSION_GRANTED) "Allow camera access for flashlight." else if(!context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_FLASH)) "No flashlight available." else null
            else -> null
        }
    }
    private fun mediaRequirement(id: String,playing: Boolean): Long = when(id) {
        "play"->PlaybackState.ACTION_PLAY; "pause"->PlaybackState.ACTION_PAUSE
        "toggle"->if(playing) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
        "next"->PlaybackState.ACTION_SKIP_TO_NEXT; "previous"->PlaybackState.ACTION_SKIP_TO_PREVIOUS
        "stop"->PlaybackState.ACTION_STOP
        "speed"->if(Build.VERSION.SDK_INT>=31) PlaybackState.ACTION_SET_PLAYBACK_SPEED else 0L
        "title","artist","position","remaining","open"->0L
        else->PlaybackState.ACTION_SEEK_TO
    }
    fun execute(id: String,p: String="",mediaPackage: String?=null): Execution {
        val spec=ActionRegistry.find(id) ?: return Execution(false,"Action not supported.")
        availability(spec,mediaPackage)?.let { return Execution(false,it) }
        if (!ActionRegistry.validate(spec,p)) return Execution(false,"Check action parameters.")
        return try {
            when {
                id=="media.open" -> openMedia(mediaPackage)
                id.startsWith("media.") -> media(id.removePrefix("media."),p,mediaPackage)
                id.startsWith("volume.") -> volume(id.removePrefix("volume."),p)
                id.startsWith("access.") -> accessibility(id.removePrefix("access."))
                id=="speak.text" -> speak(p)
                id=="speak.stop" -> { speech.stop(); Execution(true,"Speech stopped.") }
                id=="speak.repeat" -> speak(lastSpeech)
                id=="speak.rate" -> Execution(speech.setSpeechRate(p.toFloat())==TextToSpeech.SUCCESS,"Speech speed requested.")
                id=="speak.clipboard" -> {
                    if(!PulseRuntime.uiVisible) Execution(false,"Open Earbud Gestures to read the clipboard.")
                    else speak((context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty())
                }
                id=="speak.charging" -> speak(if(context.getSystemService(BatteryManager::class.java).isCharging) "Phone is charging" else "Phone is not charging")
                id=="speak.device" -> speak(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type !in listOf(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) }.joinToString { it.productName.toString() }.ifBlank { "No external audio device" })
                id=="speak.battery" -> speak("Battery ${context.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)} percent")
                id=="speak.time" -> speak(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()))
                id=="speak.date" -> speak(DateFormat.getDateInstance().format(Date()))
                id=="device.brightness" -> { Settings.System.putInt(context.contentResolver,Settings.System.SCREEN_BRIGHTNESS,(p.toInt()*255/100).coerceAtLeast(1)); Execution(true,"Brightness updated.") }
                id=="device.brightnessAuto" || id=="device.brightnessManual" -> {
                    val changed=Settings.System.putInt(context.contentResolver,Settings.System.SCREEN_BRIGHTNESS_MODE,if(id.endsWith("Auto")) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    Execution(changed,if(changed) "Brightness mode updated." else "Brightness mode unavailable.")
                }
                id.startsWith("torch.") -> {
                    val cameraId=camera.cameraIdList.firstOrNull { camera.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE)==true }?:return Execution(false,"No flashlight available.")
                    camera.setTorchMode(cameraId,when(id) { "torch.on"->true; "torch.off"->false; else->!(torchStates[cameraId]?:false) })
                    Execution(true,"Flashlight requested.")
                }
                id=="device.dnd" -> { val nm=context.getSystemService(NotificationManager::class.java); nm.setInterruptionFilter(if(nm.currentInterruptionFilter==NotificationManager.INTERRUPTION_FILTER_ALL) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL); Execution(true,"Do Not Disturb requested.") }
                id=="internal.none" -> Execution(true,"No action.")
                else -> launch(id,p)
            }
        } catch (_: SecurityException) { Execution(false,"Requires permission.") }
          catch (_: ActivityNotFoundException) { Execution(false,"No compatible application installed.") }
          catch (_: Exception) { Execution(false,"Action not supported.") }
    }
    fun speak(text: String): Execution {
        if (!ttsReady || text.isBlank()) return Execution(false,"Speech is not ready.")
        lastSpeech=text
        return Execution(speech.speak(text,TextToSpeech.QUEUE_FLUSH,null,"pulse")==TextToSpeech.SUCCESS,"Speech requested.")
    }
    private fun mediaSession(mediaPackage: String?=null): MediaController? =
        sessions().firstOrNull { mediaPackage==null || it.packageName==mediaPackage }
    fun pass(events: List<com.allen.pulse.engine.Input>,mediaPackage: String?=null): Execution {
        val player=mediaSession(mediaPackage) ?: return Execution(false,"No media playing.")
        events.forEach { e -> player.dispatchMediaButtonEvent(KeyEvent(if(e.downTime>0) e.downTime else e.time,e.time,
            if(e.down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,e.key,e.repeat,0,e.device,0,0,
            if(e.eventSource==0) android.view.InputDevice.SOURCE_KEYBOARD else e.eventSource)) }
        return Execution(true,"Command forwarded.")
    }
    private fun openMedia(mediaPackage: String?): Execution {
        if(locked || !PulseRuntime.uiVisible) return Execution(false,"Unlock phone and open Earbud Gestures to continue.")
        val packageName=mediaSession(mediaPackage)?.packageName?:return Execution(false,"No media player available.")
        val intent=context.packageManager.getLaunchIntentForPackage(packageName)?:return Execution(false,"Media application unavailable.")
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return Execution(true,"Media application opened.")
    }
    private fun media(id: String,p: String,mediaPackage: String?): Execution {
        val c=mediaSession(mediaPackage) ?: return Execution(false,if(mediaPackage==null) "No media playing." else "The selected media player is no longer available.")
        val state=c.playbackState ?: return Execution(false,"Playback state unavailable.")
        val controls=c.transportControls
        val action=when(id) {
            "play"->PlaybackState.ACTION_PLAY; "pause"->PlaybackState.ACTION_PAUSE
            "toggle"->if(state.state==PlaybackState.STATE_PLAYING) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
            "next"->PlaybackState.ACTION_SKIP_TO_NEXT; "previous"->PlaybackState.ACTION_SKIP_TO_PREVIOUS
            "stop"->PlaybackState.ACTION_STOP; "speed"->if(Build.VERSION.SDK_INT>=31) PlaybackState.ACTION_SET_PLAYBACK_SPEED else return Execution(false,"Requires Android 12.")
            "title","artist","position","remaining"->0L
            else->PlaybackState.ACTION_SEEK_TO
        }
        if(action!=0L && state.actions and action==0L) return Execution(false,"Player does not support this action.")
        when(id) {
            "play"->controls.play(); "pause"->controls.pause()
            "toggle"->if(state.state==PlaybackState.STATE_PLAYING) controls.pause() else controls.play()
            "next"->controls.skipToNext(); "previous"->controls.skipToPrevious(); "stop"->controls.stop()
            "speed"->controls.setPlaybackSpeed(p.toFloat())
            "title"->return speak(c.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE).orEmpty())
            "artist"->return speak(c.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST).orEmpty())
            "position"->{ if(state.position<0) return Execution(false,"Playback position unavailable."); return speak("${state.position/1000} seconds") }
            "remaining"->{
                val duration=c.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION)?:0
                if(duration<=0 || state.position<0) return Execution(false,"Playback duration unavailable.")
                return speak("${(duration-state.position).coerceAtLeast(0)/1000} seconds remaining")
            }
            else -> {
                if(state.position<0 && id!="timestamp" && id!="restart") return Execution(false,"Playback position unavailable.")
                val position=state.position + if(state.state==PlaybackState.STATE_PLAYING && state.lastPositionUpdateTime>0) ((SystemClock.elapsedRealtime()-state.lastPositionUpdateTime)*state.playbackSpeed).toLong() else 0
                val target=when { id=="restart"->0; id=="timestamp"->p.toLong()*1000
                    id=="seek"->position+p.toLong()*1000; id.startsWith("forward")->position+id.removePrefix("forward").toLong()*1000
                    else->position-id.removePrefix("back").toLong()*1000 }
                val duration=c.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION)?:Long.MAX_VALUE
                controls.seekTo(target.coerceIn(0,if(duration>0) duration else Long.MAX_VALUE))
            }
        }
        return Execution(true,"Sent to media player.")
    }
    private fun volume(id: String,p: String): Execution {
        val stream=when(id) { "alarm"->AudioManager.STREAM_ALARM; "ring"->AudioManager.STREAM_RING; "notification"->AudioManager.STREAM_NOTIFICATION; "call"->AudioManager.STREAM_VOICE_CALL; else->AudioManager.STREAM_MUSIC }
        val old=audio.getStreamVolume(stream)
        val max=audio.getStreamMaxVolume(stream)
        val flags=AudioManager.FLAG_SHOW_UI
        if(id in setOf("up","down","mute","restore","set")) {
            if(audio.isVolumeFixed) return Execution(false,"This device uses fixed volume controls.")
        }
        when(id) {
            "up"->{
                val target=(old+1).coerceAtMost(max)
                if(target==old) return Execution(false,"Media volume is already at maximum.")
                audio.setStreamVolume(stream,target,flags)
            }
            "down"->{
                val target=(old-1).coerceAtLeast(0)
                if(target==old) return Execution(false,"Media volume is already at minimum.")
                audio.setStreamVolume(stream,target,flags)
            }
            "mute"->{
                if(old>0) { savedVolume=old; audio.setStreamVolume(stream,0,flags) }
                else audio.setStreamVolume(stream,(savedVolume?:max.coerceAtLeast(1)).coerceIn(0,max),flags)
            }
            "restore"->audio.setStreamVolume(stream,savedVolume?:return Execution(false,"No saved volume."),flags)
            "announce"->return speak("Volume ${old*100/audio.getStreamMaxVolume(stream)} percent")
            else->{ savedVolume=old; audio.setStreamVolume(stream,p.toInt()*max/100,flags) }
        }
        val changed=audio.getStreamVolume(stream)!=old
        return if(changed) Execution(true,"Volume changed.") else Execution(false,"Android did not change the volume.")
    }
    private fun accessibility(id: String): Execution {
        val service=PulseAccessibility.instance ?: return Execution(false,"Requires accessibility access.")
        val result=when(id) {
            "scrollUp","scrollDown","pageUp","pageDown","click","focusNext","focusPrevious" -> {
                val node=service.rootInActiveWindow ?: return Execution(false,"No accessible content.")
                try { when(id) {
                    "click" -> { val focus=node.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)
                        val target=focus?:node.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
                        try { target?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)==true }
                        finally { @Suppress("DEPRECATION") target?.recycle() } }
                    "focusNext","focusPrevious"->moveFocus(node,id=="focusNext")
                    else->scroll(node,if(id=="scrollUp" || id=="pageUp") android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                }
                } finally { @Suppress("DEPRECATION") node.recycle() }
            }
            else -> service.performGlobalAction(when(id) {
                "home"->AccessibilityService.GLOBAL_ACTION_HOME; "back"->AccessibilityService.GLOBAL_ACTION_BACK
                "recents"->AccessibilityService.GLOBAL_ACTION_RECENTS; "notifications"->AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                "quick"->AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS; "lock"->AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
                "screenshot"->AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT; else->AccessibilityService.GLOBAL_ACTION_POWER_DIALOG })
        }
        return Execution(result,if(result) "Action requested." else "Action not supported on this screen.")
    }
    private fun moveFocus(root: android.view.accessibility.AccessibilityNodeInfo,next: Boolean): Boolean {
        val nodes=mutableListOf<android.view.accessibility.AccessibilityNodeInfo>()
        fun visit(node: android.view.accessibility.AccessibilityNodeInfo,depth: Int) {
            if(depth>24 || nodes.size>=200) return
            if(node.isVisibleToUser && (node.isFocusable || node.isClickable || node.isAccessibilityFocused)) nodes.add(android.view.accessibility.AccessibilityNodeInfo.obtain(node))
            for(i in 0 until node.childCount) node.getChild(i)?.let { child ->
                try { visit(child,depth+1) } finally { @Suppress("DEPRECATION") child.recycle() }
            }
        }
        visit(root,0)
        if(nodes.isEmpty()) return false
        val current=nodes.indexOfFirst { it.isAccessibilityFocused || it.isFocused }
        val index=when { current<0->if(next) 0 else nodes.lastIndex; next->(current+1)%nodes.size; else->(current-1+nodes.size)%nodes.size }
        val action=nodes[index].performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        nodes.forEach { @Suppress("DEPRECATION") it.recycle() }
        return action
    }
    private fun scroll(node: android.view.accessibility.AccessibilityNodeInfo,action: Int,depth: Int=0): Boolean {
        if(depth>20) return false
        if(node.isScrollable && node.performAction(action)) return true
        for(i in 0 until node.childCount) { val child=node.getChild(i)?:continue
            try { if(scroll(child,action,depth+1)) return true } finally { @Suppress("DEPRECATION") child.recycle() } }
        return false
    }
    private fun launch(id: String,p: String): Execution {
        val intent=when(id) {
            "settings.wifi"->Intent(Settings.Panel.ACTION_WIFI); "settings.bluetooth"->Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "settings.data"->Intent(Settings.ACTION_DATA_ROAMING_SETTINGS); "settings.airplane"->Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "app.launch"->context.packageManager.getLaunchIntentForPackage(p)?:return Execution(false,"Application unavailable.")
            "app.url"->{ val uri=Uri.parse(p); require(uri.scheme !in listOf(null,"file","content","javascript","intent")); Intent(Intent.ACTION_VIEW,uri) }
            "app.intent"->Intent.parseUri(p,Intent.URI_INTENT_SCHEME).apply {
                require(selector==null && clipData==null && data?.scheme !in listOf("file","content","javascript"))
                flags=0; component?.let { require(context.packageManager.getActivityInfo(it,0).exported) }
            }
            "open.assistant"->Intent(Intent.ACTION_VOICE_COMMAND); "open.dialer"->Intent(Intent.ACTION_DIAL)
            "open.contact"->Intent(Intent.ACTION_DIAL,Uri.fromParts("tel",p,null))
            "open.timers"->Intent(android.provider.AlarmClock.ACTION_SHOW_TIMERS)
            "open.messages"->Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING)
            "open.calendar"->Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)
            "open.notes"->Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_NOTES")
            "open.recorder"->Intent(android.provider.MediaStore.Audio.Media.RECORD_SOUND_ACTION)
            "open.navigation"->Intent(Intent.ACTION_VIEW,Uri.parse("geo:0,0?q=${Uri.encode(p)}"))
            "open.timer"->Intent(android.provider.AlarmClock.ACTION_SET_TIMER).putExtra(android.provider.AlarmClock.EXTRA_LENGTH,p.toInt()).putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI,false)
            else->return Execution(false,"Action not supported.")
        }
        if(!PulseRuntime.uiVisible) return Execution(false,"Open Earbud Gestures to launch this action.")
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return Execution(true,"Application opened.")
    }
}
