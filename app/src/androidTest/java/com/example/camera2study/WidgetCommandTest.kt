package com.example.camera2study

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetCommandTest {
    @Test fun interruptedOrReplacedSessionRejectsItsOldStopCommand() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val commands = mutableListOf<Intent>()
        val context = object : ContextWrapper(instrumentation.targetContext) {
            override fun startService(service: Intent): ComponentName? {
                commands.add(service)
                return service.component
            }
            override fun startForegroundService(service: Intent): ComponentName? = startService(service)
        }
        fun stop(session: String) = Intent("com.example.camera2study.widget.STOP")
            .setData(Uri.parse("camera-widget://stop/$session"))
        val receiver = RecordingStopWidgetProvider()
        instrumentation.runOnMainSync {
            val original = RecordingRuntime.state.value
            try {
                RecordingRuntime.state.value = RecordingState()
                receiver.onReceive(context, stop("previous-process"))
                receiver.onReceive(context, Intent("com.example.camera2study.widget.TOGGLE"))
                RecordingRuntime.beginWidgetSession()
                RecordingRuntime.state.value = RecordingState(RecordingPhase.PREPARING)
                receiver.onReceive(context, stop("previous-process"))
                receiver.onReceive(context, stop(RecordingRuntime.widgetSession))
            } finally { RecordingRuntime.state.value = original }
        }
        assertEquals(listOf(CameraForegroundService.ACTION_STOP_RECORDING), commands.map { it.action })
        assertEquals(RecordingRuntime.widgetSession, commands.single().getStringExtra("widgetSession"))
    }
}
