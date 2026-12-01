package com.allen.pulse.platform

import android.content.Context
import android.media.*
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.content.ComponentName
import android.os.*
import android.view.KeyEvent
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import com.allen.pulse.data.*
import com.allen.pulse.engine.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton

data class AudioDevice(val name: String,val kind: String,val address: String)
data class RuntimeState(val profile: Profile?=null,val preferences: Preferences=Preferences(),
    val devices: List<AudioDevice> = emptyList(),val recording: Boolean=false,val captured: Observation?=null,
    val live: String="Waiting for input",val logs: List<String> = emptyList(),val message: String="",
    val accessConnected: Boolean=false,val mediaProbe: Boolean=false,val duplicates: Int=0,
    val mediaSessions: List<MediaSummary> = emptyList(),val routing: Boolean=false,val configurationReady: Boolean=false,
    val accessibilityKeyFilterConflicts: List<String> = emptyList())
data class MediaSummary(val packageName: String,val actions: Long,val playing: Boolean)

@Singleton class PulseRuntime @Inject constructor(@param:ApplicationContext private val context: Context,
    private val dao: PulseDao,private val preferences: PreferencesStore,val actions: ActionExecutor) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val engine=GestureEngine()
    val mediaProbe: MediaProbe by lazy { MediaProbe(context,this) }
    private val mutable=MutableStateFlow(RuntimeState())
    val state=mutable.asStateFlow()
    var profiles: List<Profile> = emptyList(); private set
    var gestures: List<Gesture> = emptyList(); private set
    var macros: List<Macro> = emptyList(); private set
    private var timeout: Job?=null
    private var recordingJob: Job?=null
    private var lastRecordingEventAt=0L
    private var macroJob: Job?=null
    private var lastAction: Pair<String,String>?=null
    private var capturedProfile: Long?=null
    private var consumedSequence=false
    private var holdRepeatJob: Job?=null
    private var holdRepeatKey: Int?=null
    private var holdRepeatDevice: Int?=null
    private var holdRepeatDownTime: Long?=null
    private var holdRepeatGestureId: Long?=null
    private var holdRepeatFired=false
    private var suppressedHoldPress: Pair<Int,Long>?=null
    @Volatile private var activeMediaPackage=""
    private var sessionListenerRegistered=false
    private val sessionCallbacks=mutableMapOf<MediaSession.Token,Pair<MediaController,MediaController.Callback>>()
    private val mediaManager=context.getSystemService(MediaSessionManager::class.java)
    private val mediaListener=MediaSessionManager.OnActiveSessionsChangedListener { sessions -> cacheSessions(sessions.orEmpty()) }
    private val audio=context.getSystemService(AudioManager::class.java)
    init {
        scope.launch { combine(dao.profiles(),dao.gestures(),preferences.state) { p,g,s -> Triple(p,g,s) }.collect { (p,g,s) ->
            profiles=p; gestures=g
            val old=mutable.value.profile
            val active=p.firstOrNull { it.id==s.active && it.enabled } ?: p.firstOrNull { it.enabled }
            if(old!=active || mutable.value.preferences.enabled!=s.enabled) {
                engine.cancel(); timeout?.cancel(); macroJob?.cancel(); cancelHoldRepeat(); suppressedHoldPress=null
                if(capturedProfile!=null && capturedProfile!=active?.id) stopRecording()
            }
            mutable.update { it.copy(profile=active,preferences=s) }
            updateBindings()
            if(!mutable.value.configurationReady) mutable.update { it.copy(configurationReady=true) }
        } }
        scope.launch { dao.macros().collect { macros=it } }
        refreshMediaSessions()
        refreshAccessibilityKeyFilterConflicts()
        audio.registerAudioDeviceCallback(object: AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) { refreshDevices() }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                engine.cancel(); timeout?.cancel(); cancelHoldRepeat(); suppressedHoldPress=null; refreshDevices()
            }
        },Handler(Looper.getMainLooper()))
        refreshDevices()
    }
    private fun updateBindings() {
        val p=mutable.value.profile
        if(p!=null) engine.timing=Timing(p.click,p.hold,p.chord,p.idle,p.sequence)
        val media=activeMediaPackage
        val bindings=gestures.filter { it.profileId==p?.id && it.enabled && (it.appPackage.isEmpty() || it.appPackage==media) }
            .mapNotNull { gesture -> Fingerprint.toSignal(gesture.fingerprint)?.let { it to gesture } }
            .groupBy { it.first }.values.map { group ->
                val (signal,g)=group.firstOrNull { it.second.appPackage==media && media.isNotEmpty() }?:group.first()
                Binding(g.id,signal)
            }
        engine.bindings=bindings
        if(holdRepeatGestureId!=null && bindings.none { it.id==holdRepeatGestureId }) cancelHoldRepeat()
        val routing=mutable.value.preferences.enabled && p!=null && bindings.isNotEmpty()
        mutable.update { if(it.routing==routing) it else it.copy(routing=routing) }
    }
    fun refreshMediaSessions() {
        if(!sessionListenerRegistered) try {
            mediaManager.addOnActiveSessionsChangedListener(mediaListener,ComponentName(context,PulseNotificationListener::class.java),Handler(Looper.getMainLooper()))
            sessionListenerRegistered=true
        } catch (_: SecurityException) { }
        refreshMediaButtonTargetIfNeeded()
        scope.launch(Dispatchers.IO) {
            val sessions=actions.sessions()
            withContext(Dispatchers.Main.immediate) { cacheSessions(sessions) }
        }
    }
    private fun cacheSessions(sessions: List<MediaController>,preferredPackage: String?=null) {
        val external=sessions.filter { it.packageName!=context.packageName }
        val activeTokens=external.mapTo(mutableSetOf()) { it.sessionToken }
        sessionCallbacks.keys.filter { it !in activeTokens }.toList().forEach { token ->
            sessionCallbacks.remove(token)?.let { (controller,callback) -> runCatching { controller.unregisterCallback(callback) } }
        }
        external.forEach { controller ->
            val token=controller.sessionToken
            if(token !in sessionCallbacks) {
                val callback=object: MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        val preferred=controller.packageName.takeIf { state?.state==PlaybackState.STATE_PLAYING }
                        cacheSessions(actions.sessions(),preferred)
                        if(state?.state==PlaybackState.STATE_PLAYING) refreshMediaButtonTargetIfNeeded()
                    }
                    override fun onSessionDestroyed() { refreshSessionSnapshot() }
                }
                try {
                    controller.registerCallback(callback,Handler(Looper.getMainLooper()))
                    sessionCallbacks[token]=controller to callback
                } catch (_: RuntimeException) { }
            }
        }
        val playing=external.filter { it.playbackState?.state==android.media.session.PlaybackState.STATE_PLAYING }
        val selected=preferredPackage?.let { packageName -> playing.firstOrNull { it.packageName==packageName } }
            ?:playing.firstOrNull { it.packageName==activeMediaPackage }
            ?:playing.firstOrNull()
            ?:external.firstOrNull { it.packageName==activeMediaPackage }
            ?:external.firstOrNull()
        // Android may reorder paused sessions when system UI such as the notification
        // shade opens. Keep the current target while it still exists so its overrides
        // do not flicker back to the global gesture bindings.
        activeMediaPackage=selected?.packageName.orEmpty()
        mutable.update { it.copy(mediaSessions=external.map { c -> MediaSummary(c.packageName,c.playbackState?.actions?:0,c.playbackState?.state==android.media.session.PlaybackState.STATE_PLAYING) }) }
        updateBindings()
    }
    fun refreshMediaButtonTargetIfNeeded() {
        if(!mutable.value.routing) return
        val target=if(Build.VERSION.SDK_INT>=33)
            runCatching { mediaManager.mediaKeyEventSessionPackageName }.getOrNull()
        else null
        if(target==null || (target.isNotBlank() && target!=context.packageName))
            mediaProbe.refreshMediaButtonPriority()
    }
    private fun refreshSessionSnapshot() { cacheSessions(actions.sessions()) }
    fun refreshDevices() {
        val devices=audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { d ->
            val kind=when(d.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,AudioDeviceInfo.TYPE_BLUETOOTH_SCO,AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth"
                AudioDeviceInfo.TYPE_WIRED_HEADSET,AudioDeviceInfo.TYPE_WIRED_HEADPHONES,AudioDeviceInfo.TYPE_USB_HEADSET -> "Wired"
                else -> return@mapNotNull null
            }
            AudioDevice(d.productName.toString(),kind,try { d.address } catch (_: SecurityException) { "" })
        }.distinctBy { it.address to it.name }
        mutable.update { it.copy(devices=devices) }
        // Output enumeration does not prove the active route. Never auto-choose among multiple devices.
        if(mutable.value.preferences.automatic && devices.size==1) {
            val d=devices.single()
            profiles.firstOrNull { it.enabled && (it.connection=="Automatic" || it.connection==d.kind) && (it.address.isEmpty() || it.address==d.address) }?.let { p ->
                scope.launch { preferences.active(p.id) }
            }
        }
    }
    fun accessConnected(value: Boolean) { mutable.update { it.copy(accessConnected=value) }; if(!value) { engine.cancel(); cancelHoldRepeat(); suppressedHoldPress=null } }
    fun refreshAccessibilityKeyFilterConflicts() {
        val conflicts=runCatching {
            context.getSystemService(AccessibilityManager::class.java)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .filter { it.resolveInfo.serviceInfo.packageName!=context.packageName &&
                    (it.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS)!=0 }
                .map { it.resolveInfo.loadLabel(context.packageManager).toString() }
                .distinct()
        }.getOrDefault(emptyList())
        mutable.update { if(it.accessibilityKeyFilterConflicts==conflicts) it else it.copy(accessibilityKeyFilterConflicts=conflicts) }
    }
    fun probe(value: Boolean) { mutable.update { it.copy(mediaProbe=value) } }
    fun report(message: String) { mutable.update { it.copy(message=message) } }
    fun clearMessage() { report("") }
    fun startRecording() {
        engine.cancel(); timeout?.cancel(); recordingJob?.cancel(); cancelHoldRepeat(); suppressedHoldPress=null; engine.recording=true; capturedProfile=mutable.value.profile?.id
        lastRecordingEventAt=SystemClock.uptimeMillis()
        mutable.update { it.copy(recording=true,captured=null,live="Perform a gesture") }
        val startedAt=lastRecordingEventAt
        recordingJob=scope.launch {
            while(mutable.value.recording) {
                delay(50)
                val now=SystemClock.uptimeMillis()
                if(engine.releaseExpiredHeld(now)>0) lastRecordingEventAt=now
                if(now-startedAt>=10_000) {
                    val observation=engine.finishRecording()
                    if(observation!=null) complete(observation)
                    else {
                        engine.cancel(); engine.recording=false; capturedProfile=null
                        mutable.update { it.copy(recording=false,live="No input received. Try listening again.") }
                    }
                    return@launch
                }
                if(!engine.hasHeld && engine.pending && now-lastRecordingEventAt>=GestureEngine.RECORDING_IDLE_MS) {
                    engine.finishRecording()?.let(::complete)
                    return@launch
                }
            }
        }
    }
    fun stopRecording() { engine.cancel(); timeout?.cancel(); recordingJob?.cancel(); cancelHoldRepeat(); suppressedHoldPress=null; engine.recording=false; capturedProfile=null; mutable.update { it.copy(recording=false) } }
    fun clearCapture() { mutable.update { it.copy(captured=null) } }
    fun input(event: KeyEvent,source: String): Boolean {
        val heldRepeatPress=event.action==KeyEvent.ACTION_UP && finishHoldRepeat(event)
        val recording=mutable.value.recording
        val configuredKey=gestures.any { it.profileId==mutable.value.profile?.id && it.enabled && Fingerprint.containsKey(it.fingerprint,event.keyCode) }
        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0 && (event.keyCode in supportedKeys || configuredKey))
            refreshSessionSnapshot()
        updateBindings()
        val mappedKey=engine.bindings.any { Fingerprint.containsKey(it.fingerprint,event.keyCode) } || heldRepeatPress
        if(event.keyCode !in supportedKeys && !recording && !mappedKey) return false
        // Built-in phone volume buttons must not become accidental headset shortcuts.
        if(event.keyCode in setOf(KeyEvent.KEYCODE_VOLUME_UP,KeyEvent.KEYCODE_VOLUME_DOWN) && event.device?.isExternal!=true && !(recording && source=="Media session") && !heldRepeatPress) return false
        val eligible=mutable.value.preferences.enabled && mappedKey
        val consume=recording || eligible || consumedSequence
        val semantic=event.keyCode in semanticKeys
        val raw=Input(event.keyCode,event.action==KeyEvent.ACTION_DOWN,event.eventTime,event.deviceId,event.repeatCount,semantic,event.downTime,event.source)
        updateHoldRepeat(event,eligible && !recording)
        val line="${event.eventTime} · $source · ${KeyEvent.keyCodeToString(event.keyCode)} ${if(raw.down) "DOWN" else "UP"} repeat=${event.repeatCount} device=${event.deviceId} source=${event.source}"
        mutable.update { it.copy(live=line,logs=(it.logs+line).takeLast(160)) }
        if(!consume) return false
        if(recording) {
            lastRecordingEventAt=event.eventTime
            engine.offer(raw)
            mutable.update { it.copy(duplicates=engine.duplicates) }
            return true
        }
        engine.process(raw).forEach(::complete)
        consumedSequence=engine.pending
        mutable.update { it.copy(duplicates=engine.duplicates) }
        timeout?.cancel()
        if(engine.pending) timeout=scope.launch {
            while(engine.pending) {
                delay(engine.remainingTimeout(SystemClock.uptimeMillis()).coerceAtLeast(1))
                engine.tick(SystemClock.uptimeMillis())?.let(::complete)
            }
            consumedSequence=false
        }
        return true
    }
    private data class HoldRepeatCommand(val action: String,val parameter: String,val mediaPackage: String?,val interval: Long)

    private fun updateHoldRepeat(event: KeyEvent,eligible: Boolean) {
        if(event.action!=KeyEvent.ACTION_DOWN || event.repeatCount!=0 || !eligible || mutable.value.recording) return
        val key=event.keyCode
        val signal="HOLD|${Fingerprint.commandForKey(key)}"
        if(engine.bindings.any { it.fingerprint.startsWith("$signal|") }) return
        val binding=engine.bindings.firstOrNull { it.fingerprint==signal } ?: return
        val gesture=gestures.firstOrNull { it.id==binding.id } ?: return
        if(holdRepeatCommand(gesture)==null) return

        cancelHoldRepeat()
        val device=event.deviceId
        val downTime=event.downTime
        val gestureId=gesture.id
        holdRepeatKey=key
        holdRepeatDevice=device
        holdRepeatDownTime=downTime
        holdRepeatGestureId=gestureId
        val holdMs=mutable.value.profile?.hold ?: engine.timing.hold
        holdRepeatJob=scope.launch {
            delay(holdMs)
            if(!holdRepeatStillActive(key,device,downTime,gesture)) return@launch
            val command=gestures.firstOrNull { it.id==gestureId }?.let(::holdRepeatCommand) ?: return@launch
            holdRepeatFired=true
            val first=execute(command.action,command.parameter,command.mediaPackage)
            report(first.message)
            if(!first.success) return@launch
            lastAction=command.action to command.parameter
            scope.launch { preferences.recent(command.action) }
            while(holdRepeatStillActive(key,device,downTime,gesture)) {
                delay(command.interval)
                if(!holdRepeatStillActive(key,device,downTime,gesture)) break
                if(!actions.execute(command.action,command.parameter,command.mediaPackage).success) break
            }
        }
    }

    private fun holdRepeatCommand(gesture: Gesture): HoldRepeatCommand? {
        val packageName=gesture.appPackage.ifBlank { activeMediaPackage }.ifBlank { null }
        val action: String
        val parameter: String
        val targetPackage: String?
        if(gesture.inputId==GestureInputs.CUSTOM_ACTION) {
            action=gesture.action
            parameter=gesture.parameter
            targetPackage=packageName
        } else {
            val (resolved,target)=logical(gesture.inputId,packageName) ?: return null
            action=resolved.action
            parameter=resolved.parameter
            targetPackage=target
        }
        // Repeating toggles would rapidly undo themselves; Pulse internals and macros
        // also have their own stateful execution paths, so they stay one-shot.
        if(action in setOf("media.toggle","volume.mute","torch.toggle","device.dnd","internal.pass") ||
            action.startsWith("internal.") || action.startsWith("macro.")) return null
        val interval=if(action=="volume.up" || action=="volume.down") VOLUME_ACTION_REPEAT_MS else GENERIC_ACTION_REPEAT_MS
        return HoldRepeatCommand(action,parameter,targetPackage,interval)
    }

    private fun holdRepeatStillActive(key: Int,device: Int,downTime: Long,gesture: Gesture): Boolean {
        val current=gestures.firstOrNull { it.id==gesture.id } ?: return false
        return holdRepeatKey==key && holdRepeatDevice==device && holdRepeatDownTime==downTime &&
            holdRepeatGestureId==gesture.id && mutable.value.preferences.enabled && !mutable.value.recording &&
            engine.bindings.any { it.id==gesture.id } && current.enabled && current.profileId==gesture.profileId &&
            current.fingerprint==gesture.fingerprint && current.inputId==gesture.inputId &&
            current.action==gesture.action && current.parameter==gesture.parameter
    }

    private fun finishHoldRepeat(event: KeyEvent): Boolean {
        if(holdRepeatKey!=event.keyCode || holdRepeatDevice!=event.deviceId || holdRepeatDownTime!=event.downTime) return false
        val repeated=holdRepeatFired
        val key=holdRepeatKey
        val downTime=holdRepeatDownTime
        cancelHoldRepeat()
        if(repeated && key!=null && downTime!=null) suppressedHoldPress=key to downTime
        return true
    }

    private fun cancelHoldRepeat() {
        holdRepeatJob?.cancel(); holdRepeatJob=null
        holdRepeatKey=null; holdRepeatDevice=null; holdRepeatDownTime=null; holdRepeatGestureId=null
        holdRepeatFired=false
    }

    private fun complete(observation: Observation) {
        consumedSequence=false
        if(mutable.value.recording) {
            recordingJob?.cancel(); engine.cancel(); engine.recording=false; capturedProfile=null
            mutable.update { it.copy(recording=false,captured=observation,live="Gesture captured") }
            return
        }
        val heldPress=suppressedHoldPress
        if(heldPress!=null && observation.events.any { it.key==heldPress.first && it.downTime==heldPress.second }) {
            suppressedHoldPress=null
            return
        }
        val mapping=gestures.firstOrNull { it.id==observation.matched }
        if(mapping==null || (mapping.inputId==GestureInputs.CUSTOM_ACTION && mapping.action=="internal.pass")) {
            report(passUnmatched(observation.events).message)
        } else {
            val targetPackage=mapping.appPackage.ifBlank { activeMediaPackage }.ifBlank { null }
            runInput(mapping.inputId,mapping.action,mapping.parameter,targetPackage)
        }
    }

    /** Callback-only headsets may turn one hold into many repeated media-button callbacks. */
    fun passUnmatched(events: List<Input>): Execution {
        if(events.size==1 && events.single().down && events.single().repeat>0)
            return Execution(true,"Repeated media input suppressed.")
        val forwarded=if(events.any { it.repeat>0 }) {
            val down=events.firstOrNull { it.down && it.repeat==0 }
            val up=events.lastOrNull { !it.down }
            if(down!=null && up!=null) listOf(down,up) else events.filter { it.repeat==0 }
        } else events
        if(forwarded.isEmpty()) return Execution(true,"Repeated media input ignored.")
        return actions.pass(forwarded,activeMediaPackage.ifBlank { null })
    }

    /** Stage 4: interpret the saved logical input against the active player's current state. */
    private fun logical(inputId: String,mediaPackage: String?=null): Pair<ResolvedGestureAction,String?>? {
        val sessions=actions.sessions()
        val player=if(mediaPackage!=null) sessions.firstOrNull { it.packageName==mediaPackage }
            else sessions.firstOrNull { it.packageName==activeMediaPackage } ?: sessions.firstOrNull()
        if(mediaPackage!=null && player==null) return null
        val context=PlaybackContext(
            playing=player?.playbackState?.state==PlaybackState.STATE_PLAYING,
            canSeek=player?.let { it.playbackState?.actions?.and(PlaybackState.ACTION_SEEK_TO)!=0L }==true
        )
        val resolved=GestureInputs.resolve(inputId,context) ?: return null
        return resolved to player?.packageName
    }

    fun runInput(inputId: String, customAction: String="", parameter: String="",mediaPackage: String?=null) {
        val sessions=actions.sessions()
        val selectedPackage=mediaPackage ?: sessions.firstOrNull { it.packageName==activeMediaPackage }?.packageName ?: sessions.firstOrNull()?.packageName
        if(inputId==GestureInputs.CUSTOM_ACTION) {
            if(customAction.isBlank()) report("Choose an action for this input.") else run(customAction,parameter,selectedPackage)
            return
        }
        val (resolved,targetPackage)=logical(inputId,selectedPackage) ?: return report("Gesture input unavailable.")
        run(resolved.action,resolved.parameter,targetPackage)
    }

    fun run(id: String,p: String="",mediaPackage: String?=null) {
        if(id.startsWith("macro.")) {
            if(macroJob?.isActive==true) { report("A macro is already running."); return }
            val macro=macros.firstOrNull { "macro.${it.id}"==id }?:return report("Macro unavailable.")
            macroJob=scope.launch {
                try {
                    val json=JSONArray(macro.steps)
                    val steps=(0 until json.length()).map { i -> val s=json.getJSONObject(i); Step(s.getString("action"),s.optString("parameter"),s.optLong("delay"),s.optString("condition","Always")) }
                    MacroRunner().run(steps,macro.stopOnFailure,condition={ condition ->
                        when(condition) { "Unlocked"->!actions.locked; "Locked"->actions.locked
                            "Media playing"->mutable.value.mediaSessions.any { it.playing }
                            "Device connected"->mutable.value.devices.isNotEmpty(); else->condition=="Always" }
                    }) { action,parameter -> val result=execute(action,parameter,mediaPackage); report(result.message); result.success }
                } catch (e: CancellationException) { throw e }
                  catch (_: Exception) { report("Invalid macro.") }
            }
        } else {
            val result=execute(id,p,mediaPackage); report(result.message)
            if(result.success && id!="internal.repeat") { lastAction=id to p; scope.launch { preferences.recent(id) } }
        }
    }
    private fun execute(id: String,p: String,mediaPackage: String?=null): Execution {
        val result=when(id) {
            "internal.next","internal.previous" -> {
                val enabled=profiles.filter { it.enabled }; if(enabled.isEmpty()) return Execution(false,"No enabled profile.")
                val index=enabled.indexOfFirst { it.id==mutable.value.profile?.id }
                val next=enabled[(index+(if(id.endsWith("next")) 1 else enabled.size-1)).mod(enabled.size)]
                scope.launch { preferences.active(next.id) }; Execution(true,"Profile switched.")
            }
            "internal.pause" -> { scope.launch { preferences.bool("enabled",false) }; Execution(true,"Controller paused.") }
            "internal.voice" -> { scope.launch { preferences.bool("voice",!mutable.value.preferences.voice) }; Execution(true,"Voice feedback changed.") }
            "internal.haptic" -> { scope.launch { preferences.bool("haptic",!mutable.value.preferences.haptic) }; Execution(true,"Haptic feedback changed.") }
            "internal.activate" -> {
                val selected=profiles.firstOrNull { it.id==p.toLongOrNull() && it.enabled }?:return Execution(false,"Profile unavailable.")
                scope.launch { preferences.active(selected.id); preferences.bool("automatic",false) }; Execution(true,"Profile activated.")
            }
            "internal.profile" -> actions.speak(mutable.value.profile?.name?:"No active profile")
            "internal.repeat" -> lastAction?.let { execute(it.first,it.second) }?:Execution(false,"No previous action.")
            "internal.pass" -> Execution(false,"Pass through requires an original input event.")
            else -> actions.execute(id,p,mediaPackage)
        }
        if(result.success && mutable.value.preferences.haptic) {
            @Suppress("DEPRECATION") val vibrator=context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            vibrator.vibrate(VibrationEffect.createOneShot(20,VibrationEffect.DEFAULT_AMPLITUDE))
        }
        if(mutable.value.preferences.voice && !id.startsWith("speak.")) actions.speak(result.message)
        return result
    }
    fun cancelMacro() { macroJob?.cancel(); report("Macro stopped.") }
    companion object Keys {
        private const val VOLUME_ACTION_REPEAT_MS=150L
        private const val GENERIC_ACTION_REPEAT_MS=250L
        var uiVisible=false
        val semanticKeys=setOf(KeyEvent.KEYCODE_MEDIA_NEXT,KeyEvent.KEYCODE_MEDIA_PREVIOUS,KeyEvent.KEYCODE_MEDIA_PLAY,KeyEvent.KEYCODE_MEDIA_PAUSE,KeyEvent.KEYCODE_MEDIA_STOP,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,KeyEvent.KEYCODE_MEDIA_REWIND)
        val supportedKeys=semanticKeys+setOf(KeyEvent.KEYCODE_HEADSETHOOK,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,KeyEvent.KEYCODE_VOLUME_UP,KeyEvent.KEYCODE_VOLUME_DOWN)
    }
}
