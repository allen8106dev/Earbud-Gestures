package com.allen.pulse

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import android.os.SystemClock
import android.view.KeyEvent
import org.junit.Assert.*
import kotlinx.coroutines.flow.first

class UiSmokeTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    private val createdNames=mutableSetOf<String>()
    private lateinit var previous: com.allen.pulse.data.Preferences
    @org.junit.Before fun snapshotSettings() {
        previous=kotlinx.coroutines.runBlocking {
            com.allen.pulse.data.PreferencesStore(compose.activity).state.first()
        }
    }
    @org.junit.After fun restoreSettings() {
        val runtime=compose.activity.runtime
        compose.runOnUiThread {
            val vm=androidx.lifecycle.ViewModelProvider(compose.activity)[PulseViewModel::class.java]
            runtime.profiles.filter { it.name in createdNames }.forEach(vm::delete)
        }
        compose.waitUntil(10000) { runtime.profiles.none { it.name in createdNames } }
        kotlinx.coroutines.runBlocking {
            val settings=com.allen.pulse.data.PreferencesStore(compose.activity)
            settings.active(previous.active)
            settings.bool("automatic",previous.automatic)
            settings.bool("enabled",previous.enabled)
        }
    }
    @Test fun launchNavigationAndProfileCreation() {
        val name="Smoke headset ${SystemClock.uptimeMillis()}"
        createdNames.add(name)
        compose.onNodeWithText("Profiles").assertIsDisplayed()
        compose.onNodeWithText("Actions").performClick()
        compose.onNodeWithText("Search actions").assertIsDisplayed()
        compose.onNodeWithText("Settings").performClick()
        compose.onNodeWithText("Controller enabled").assertIsDisplayed()
        compose.onNodeWithText("Profiles").performClick()
        compose.onNodeWithText("+ New").performClick()
        compose.onNodeWithText("Profile name").performTextInput(name)
        compose.onNodeWithText("Save profile").assertIsEnabled()
        compose.onNodeWithText("Save profile").performClick()
        compose.onNodeWithText("Save profile").assertDoesNotExist()
        compose.waitUntil(10000) { compose.activity.runtime.profiles.any { it.name==name } || compose.activity.runtime.state.value.message.isNotEmpty() }
        assertTrue("Profile save failed: ${compose.activity.runtime.state.value.message}; profiles=${compose.activity.runtime.profiles}",compose.activity.runtime.profiles.any { it.name==name })
        compose.onNodeWithText("Profiles").assertIsDisplayed()
    }
    @Test fun realActivityAdapterRecordsWithoutExecuting() {
        val runtime=compose.activity.runtime
        compose.runOnUiThread {
            runtime.startRecording()
            val time=SystemClock.uptimeMillis()
            compose.activity.onKeyDown(KeyEvent.KEYCODE_HEADSETHOOK,KeyEvent(time,time,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_HEADSETHOOK,0))
            compose.activity.onKeyUp(KeyEvent.KEYCODE_HEADSETHOOK,KeyEvent(time,time+40,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_HEADSETHOOK,0))
        }
        compose.waitUntil(10000) { runtime.state.value.captured!=null }
        assertEquals("TOGGLE",runtime.state.value.captured!!.fingerprint)
        assertEquals(2,runtime.state.value.captured!!.events.size)
        assertFalse(runtime.state.value.recording)
    }

    @Test fun recordingOpensActionsAndSelectionSavesWorkingMapping() {
        val name="Add gesture ${SystemClock.uptimeMillis()}"
        createdNames.add(name)
        compose.onNodeWithText("Profiles").assertIsDisplayed()
        compose.onNodeWithText("+ New").performClick()
        compose.onNodeWithText("Profile name").performTextInput(name)
        compose.onNodeWithText("Save profile").performClick()
        compose.waitUntil(10000) { compose.activity.runtime.profiles.any { it.name==name } }
        compose.onNodeWithText(name).performClick()
        compose.onNodeWithText("+  Add gesture").performClick()
        compose.waitUntil(10000) { compose.activity.runtime.state.value.recording }
        sendGesture(KeyEvent.KEYCODE_HEADSETHOOK)
        compose.waitUntil(10000) { compose.activity.runtime.state.value.captured?.fingerprint=="TOGGLE" }
        compose.waitUntil(10000) { compose.onAllNodesWithText("Choose an action").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Search actions").performTextInput("Increase media volume")
        compose.onNodeWithText("Increase media volume").performClick()
        val runtime=compose.activity.runtime
        compose.waitUntil(10000) { runtime.gestures.any { it.profileId==runtime.profiles.first { p -> p.name==name }.id } && runtime.state.value.preferences.enabled }
        compose.onNodeWithText("Choose an action").assertDoesNotExist()
        val mapping=runtime.gestures.first { it.profileId==runtime.profiles.first { p -> p.name==name }.id }
        assertEquals("volume.up",mapping.action)
        assertEquals("Increase media volume",mapping.name)
        compose.runOnUiThread { runtime.clearMessage() }
        val audio=compose.activity.getSystemService(android.media.AudioManager::class.java)
        val before=audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        try {
            sendGesture(KeyEvent.KEYCODE_HEADSETHOOK)
            compose.waitUntil(10000) { runtime.state.value.message=="Volume requested." }
            assertTrue(runtime.state.value.routing)
            assertEquals(minOf(before+1,audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)),
                audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC))
        } finally { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC,before,0) }

    }

    private fun sendGesture(keyCode: Int) {
        compose.runOnUiThread {
            val time=SystemClock.uptimeMillis()
            compose.activity.onKeyDown(keyCode,KeyEvent(time,time,KeyEvent.ACTION_DOWN,keyCode,0))
            compose.activity.onKeyUp(keyCode,KeyEvent(time,time+40,KeyEvent.ACTION_UP,keyCode,0))
        }
    }
}
