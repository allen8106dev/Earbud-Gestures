package com.allen.pulse.platform

import android.accessibilityservice.AccessibilityService
import android.app.*
import android.content.*
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.*
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.core.app.NotificationCompat
import com.allen.pulse.MainActivity
import com.allen.pulse.R
import com.allen.pulse.data.PreferencesStore
import com.allen.pulse.engine.Input
import com.allen.pulse.engine.TransportCallbackBuffer
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject

@AndroidEntryPoint class PulseAccessibility: AccessibilityService() {
    @Inject lateinit var runtime: PulseRuntime
    companion object { var instance: PulseAccessibility?=null; private set }
    override fun onServiceConnected() { instance=this; runtime.accessConnected(true); runtime.refreshAccessibilityKeyFilterConflicts() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* No screen content is retained. */ }
    override fun onInterrupt() { runtime.stopRecording() }
    override fun onKeyEvent(event: KeyEvent): Boolean = runtime.input(event,"Accessibility")
    override fun onDestroy() { instance=null; runtime.accessConnected(false); runtime.refreshAccessibilityKeyFilterConflicts(); super.onDestroy() }
}

/** Only grants authorized session discovery. Notification contents are never read. */
class PulseNotificationListener: NotificationListenerService()

/** Silent playback keeps the session eligible while recording or routing gestures in the background. */
class MediaProbe(private val context: Context,private val runtime: PulseRuntime) {
    private var session: MediaSession?=null
    private var silence: MediaPlayer?=null
    private var captureRequested=false
    private var persistentRequested=false
    private var routingWakeMode=false
    private var priorityRefreshUntil=0L
    private val priorityRefreshRunnable=Runnable {
        if(!persistentRequested || session==null) return@Runnable
        val player=silence ?: return@Runnable
        if(!runCatching { player.isPlaying }.getOrDefault(false)) return@Runnable
        try {
            // Android routes AVRCP media buttons directly to the UID whose audio
            // playback most recently became active. Refresh our silent track after
            // another player starts so its commands reach the gesture session first.
            player.pause()
            priorityRefreshUntil=SystemClock.uptimeMillis()+1_500L
            handler.postDelayed({
                if(persistentRequested && silence===player && session!=null)
                    runCatching { player.start() }
            },120L)
        } catch (_: RuntimeException) { }
    }
    private val handler=Handler(Looper.getMainLooper())
    private val transportCallbacks=TransportCallbackBuffer()
    private val flushTransport=Runnable { flushTransportCallbacks() }

    fun start() {
        captureRequested=true
        try { ensureStarted() } catch(e: Exception) { captureRequested=false; throw e }
    }
    fun stop() { captureRequested=false; stopIfUnused() }
    fun startPersistent() {
        persistentRequested=true
        try { ensureStarted() } catch(e: Exception) { persistentRequested=false; throw e }
    }
    fun stopPersistent() {
        persistentRequested=false
        handler.removeCallbacks(priorityRefreshRunnable)
        if(captureRequested) setRoutingWakeMode(false)
        stopIfUnused()
    }

    fun refreshMediaButtonPriority() {
        if(!persistentRequested || SystemClock.uptimeMillis()<priorityRefreshUntil) return
        handler.removeCallbacks(priorityRefreshRunnable)
        handler.postDelayed(priorityRefreshRunnable,500L)
    }

    private fun ensureStarted() {
        if(session!=null) { setRoutingWakeMode(persistentRequested); return }
        val activeSession=MediaSession(context,"Earbud Gestures input probe").apply {
            setCallback(object: MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    @Suppress("DEPRECATION") val key=mediaButtonIntent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)?:return false
                    val handled=runtime.input(key,"Media session")
                    if(!handled) runtime.passUnmatched(listOf(com.allen.pulse.engine.Input(key.keyCode,key.action==KeyEvent.ACTION_DOWN,key.eventTime,
                        key.deviceId,key.repeatCount,key.keyCode in PulseRuntime.semanticKeys,key.downTime,key.source)))
                    return true
                }
                override fun onPlay() { acceptTransportCallback(KeyEvent.KEYCODE_MEDIA_PLAY) }
                override fun onPause() { acceptTransportCallback(KeyEvent.KEYCODE_MEDIA_PAUSE) }
                override fun onSkipToNext() { acceptTransportCallback(KeyEvent.KEYCODE_MEDIA_NEXT) }
                override fun onSkipToPrevious() { acceptTransportCallback(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                override fun onFastForward() { acceptTransportCallback(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) }
                override fun onRewind() { acceptTransportCallback(KeyEvent.KEYCODE_MEDIA_REWIND) }
                override fun onStop() { acceptTransportCallback(KeyEvent.KEYCODE_MEDIA_STOP) }
            },Handler(Looper.getMainLooper()))
        }
        val player=MediaPlayer()
        try {
            // Keep the CPU awake only for persistent routing; short foreground
            // recordings do not need a wake lock.
            player.setWakeMode(context.applicationContext,if(persistentRequested) PowerManager.PARTIAL_WAKE_LOCK else 0)
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            player.setDataSource(silenceFile().absolutePath)
            player.isLooping=true
            player.setVolume(0f,0f)
            player.prepare()
            player.start()
            activeSession.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING,0,1f)
                .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_STOP).build())
            activeSession.isActive=true
            session=activeSession
            silence=player
            routingWakeMode=persistentRequested
            runtime.probe(true)
        } catch(e: Exception) {
            runCatching { player.release() }
            activeSession.release()
            throw e
        }
    }
    private fun setRoutingWakeMode(enabled: Boolean) {
        if(routingWakeMode==enabled) return
        silence?.setWakeMode(context.applicationContext,if(enabled) PowerManager.PARTIAL_WAKE_LOCK else 0)
        routingWakeMode=enabled
    }
    private fun stopIfUnused() {
        if(captureRequested || persistentRequested) return
        handler.removeCallbacks(flushTransport)
        flushTransportCallbacks()
        silence?.let { player -> runCatching { if(player.isPlaying) player.stop() }; runCatching { player.release() } }
        silence=null
        routingWakeMode=false
        session?.let { it.isActive=false; it.release() }
        session=null
        runtime.probe(false)
    }

    private fun acceptTransportCallback(keyCode: Int) {
        val now=SystemClock.uptimeMillis()
        val timing=runtime.state.value.profile
        transportCallbacks.holdMs=timing?.hold?:650L
        transportCallbacks.clickMs=timing?.click?:650L
        transportCallbacks.quietMs=maxOf(900L,transportCallbacks.holdMs+250,transportCallbacks.clickMs+100)
        transportCallbacks.accept(keyCode,now).takeIf { it.isNotEmpty() }?.let(::routeTransportCallbacks)
        handler.removeCallbacks(flushTransport)
        handler.postDelayed(flushTransport,transportCallbacks.quietMs)
    }

    private fun flushTransportCallbacks() {
        transportCallbacks.finish(SystemClock.uptimeMillis()).takeIf { it.isNotEmpty() }?.let(::routeTransportCallbacks)
    }

    private fun routeTransportCallbacks(events: List<Input>) {
        var handled=false
        events.forEach { event ->
            val source=if(event.eventSource==0) android.view.InputDevice.SOURCE_KEYBOARD else event.eventSource
            val key=KeyEvent(event.downTime,event.time,if(event.down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
                event.key,event.repeat,0,event.device,0,0,source)
            handled=runtime.input(key,"Media transport") || handled
        }
        if(!handled) runtime.passUnmatched(events)
    }

    private fun silenceFile(): java.io.File {
        val file=java.io.File(context.cacheDir,"pulse-recording-silence.wav")
        if(file.length()>44) return file
        val sampleRate=16_000
        val dataSize=sampleRate*2*3
        val bytes=java.nio.ByteBuffer.allocate(44+dataSize).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(36+dataSize).put("WAVEfmt ".toByteArray())
        bytes.putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate*2).putShort(2).putShort(16)
        bytes.put("data".toByteArray()).putInt(dataSize)
        repeat(dataSize/2) { bytes.putShort(0) }
        java.io.FileOutputStream(file).use { it.write(bytes.array()) }
        return file
    }
}

@AndroidEntryPoint class ControllerService: Service() {
    @Inject lateinit var runtime: PulseRuntime
    @Inject lateinit var preferences: PreferencesStore
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var monitorMode=false
    private var observersStarted=false
    private var mediaProbeRetry: Job?=null
    private var routingWakeLock: PowerManager.WakeLock?=null
    private val servicePreferences by lazy { getSharedPreferences("controller_service",MODE_PRIVATE) }
    override fun onBind(intent: Intent?)=null
    override fun onCreate() {
        super.onCreate()
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("controller","Controller",NotificationManager.IMPORTANCE_LOW))
    }
    private fun notification(): Notification {
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val toggle=PendingIntent.getService(this,1,Intent(this,ControllerService::class.java).setAction("toggle"),PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this,"controller").setSmallIcon(R.drawable.ic_pulse)
            .setContentTitle(runtime.state.value.profile?.name?:getString(R.string.app_name))
            .setContentText(if(runtime.state.value.routing) "Gesture routing active" else if(runtime.state.value.preferences.enabled) "Controller ready" else "Controller paused")
            .setContentIntent(open).setOngoing(true).setSilent(true)
            .addAction(0,if(runtime.state.value.preferences.enabled) "Pause" else "Resume",toggle).build()
    }
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        when(intent?.action) {
            "route" -> setMonitorMode(false)
            "monitor","toggle" -> setMonitorMode(true)
            null -> monitorMode=servicePreferences.getBoolean("monitor_mode",true)
            else -> if(!observersStarted) monitorMode=servicePreferences.getBoolean("monitor_mode",true)
        }
        try { updateForegroundType(runtime.state.value.routing) } catch (_: RuntimeException) {
            runtime.report("Could not start background gesture routing. Open Earbud Gestures and try again.")
            stopSelf(); return START_NOT_STICKY
        }
        updateRoutingWakeLock(runtime.state.value.routing)
        if(!observersStarted) {
            observersStarted=true
            scope.launch { runtime.state.map { it.profile?.name to it.preferences.enabled }.distinctUntilChanged().collect {
                getSystemService(NotificationManager::class.java).notify(1,notification())
            } }
            scope.launch { runtime.state.filter { it.configurationReady }.map { it.routing }.distinctUntilChanged().collect { routing ->
                keepMediaProbeAvailable(routing)
                updateRoutingWakeLock(routing)
                if(!monitorMode && !routing) { stopSelf(); return@collect }
                runCatching { updateForegroundType(routing) }.onFailure {
                    runtime.report("Background gesture routing stopped.")
                    stopSelf()
                }
                getSystemService(NotificationManager::class.java).notify(1,notification())
            } }
        }
        if(intent?.action=="toggle") scope.launch { preferences.bool("enabled",!runtime.state.value.preferences.enabled) }
        return START_STICKY
    }
    private fun setMonitorMode(enabled: Boolean) {
        monitorMode=enabled
        servicePreferences.edit().putBoolean("monitor_mode",enabled).commit()
    }
    private fun keepMediaProbeAvailable(routing: Boolean) {
        mediaProbeRetry?.cancel()
        if(!routing) {
            runtime.mediaProbe.stopPersistent()
            return
        }
        mediaProbeRetry=scope.launch {
            var reportedFailure=false
            while(isActive) {
                try {
                    runtime.mediaProbe.startPersistent()
                    runtime.refreshMediaButtonTargetIfNeeded()
                    return@launch
                } catch (_: Exception) {
                    // Accessibility key filtering can still route gestures while Android
                    // temporarily prevents Pulse from activating its silent media session.
                    if(!reportedFailure) {
                        runtime.report("Media session unavailable; retrying background routing.")
                        reportedFailure=true
                    }
                    delay(3_000)
                }
            }
        }
    }
    private fun updateForegroundType(routing: Boolean) {
        val type=when {
            monitorMode && routing -> android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            monitorMode -> android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            else -> android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        }
        startForeground(1,notification(),type)
    }
    private fun updateRoutingWakeLock(enabled: Boolean) {
        if(enabled) {
            try {
                val lock=routingWakeLock ?: getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"com.allen.pulse:gesture-routing")
                    .apply { setReferenceCounted(false) }
                if(!lock.isHeld) lock.acquire()
                routingWakeLock=lock
            } catch (_: RuntimeException) {
                runtime.report("Could not keep the CPU awake for screen-off gesture routing.")
            }
        } else {
            routingWakeLock?.let { lock -> if(lock.isHeld) lock.release() }
            routingWakeLock=null
        }
    }
    override fun onDestroy() {
        mediaProbeRetry?.cancel()
        runtime.mediaProbe.stopPersistent()
        updateRoutingWakeLock(false)
        scope.cancel()
        super.onDestroy()
    }
}

@AndroidEntryPoint class BootReceiver: BroadcastReceiver() {
    @Inject lateinit var preferences: PreferencesStore
    override fun onReceive(context: Context,intent: Intent) {
        if(intent.action!=Intent.ACTION_BOOT_COMPLETED) return
        val pending=goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val p=preferences.state.first()
                if(p.reboot && p.enabled && (Build.VERSION.SDK_INT<31 || context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)==android.content.pm.PackageManager.PERMISSION_GRANTED)) {
                    try { context.startForegroundService(Intent(context,ControllerService::class.java).setAction("monitor")) } catch (_: RuntimeException) { /* User can restart from Pulse. */ }
                }
            } finally { pending.finish() }
        }
    }
}
