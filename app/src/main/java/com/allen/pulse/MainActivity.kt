package com.allen.pulse

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.allen.pulse.platform.*
import com.allen.pulse.ui.PulseApp
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint class MainActivity: ComponentActivity() {
    @Inject lateinit var runtime: PulseRuntime
    lateinit var probe: MediaProbe
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge()
        probe=runtime.mediaProbe
        val model=ViewModelProvider(this)[PulseViewModel::class.java]
        setContent { PulseApp(model,probe) }
    }
    override fun onResume() { super.onResume(); PulseRuntime.uiVisible=true; runtime.refreshDevices(); runtime.refreshMediaSessions() }
    override fun onPause() { PulseRuntime.uiVisible=false; super.onPause() }
    override fun onDestroy() { probe.stop(); runtime.stopRecording(); super.onDestroy() }
    override fun onKeyDown(keyCode: Int,event: KeyEvent): Boolean = runtime.input(event,"Activity") || super.onKeyDown(keyCode,event)
    override fun onKeyUp(keyCode: Int,event: KeyEvent): Boolean = runtime.input(event,"Activity") || super.onKeyUp(keyCode,event)
}
