package com.example.camera2study

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.camera2study.util.RecordingJournal
import com.example.camera2study.util.TrialResultText
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TrialAndStopResultTest {
    @Test fun legacyProtectionRequiresSuccessfulFinalizeForTheSameSegment() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val recording = RecordingJournal.begin(ctx, "app", "regression")
        val id = recording.getString("id")
        val reason = "기기 과열로 녹화를 종료합니다"
        val item = JSONObject().put("status", "CHECK").put("error", reason).put("fileVerification", "VERIFIED")
            .put("bytes", 512).put("encodedBytes", 256).put("durationMs", 900)
        val event = JSONObject().put("type", "segment_finalized").put("segment", 1)
            .put("details", JSONObject().put("errorCode", 0))
        recording.put("schemaVersion", 4).put("status", "ERROR").put("reason", "resource_error").put("error", reason)
            .put("segments", JSONArray().put(item)).put("diagnostics", JSONArray().put(event))
        try {
            fun read(): JSONObject {
                RecordingJournal.save(ctx, recording)
                return RecordingJournal.sessions(ctx, sessionId = id).single()
            }
            assertEquals("STOPPED", read().getString("status"))
            assertEquals("COMPLETE", read().getJSONArray("segments").getJSONObject(0).getString("status"))
            event.put("segment", 2)
            assertEquals("ERROR", read().getString("status"))
            event.put("segment", 1).getJSONObject("details").put("errorCode", 6)
            assertEquals("CHECK", read().getJSONArray("segments").getJSONObject(0).getString("status"))
        } finally { File(RecordingJournal.directory(ctx), "$id.json").delete() }
    }

    @Test fun unavailableMetadataDoesNotReportSuccessfulFocusOrAnAssumedPhysicalLens() {
        val trial = JSONObject().put("cameraId", "0").put("back", true).put("requestedZoom", 2).put("quality", "HD").put("fps", 30)
        val missing = TrialResultText.format(trial, null)
        assertTrue(missing.contains("실제 물리 렌즈 ID: 기기에서 정보 미제공"))
        assertTrue(missing.contains("AF 상태 관측: 기기에서 정보 미제공"))
        assertFalse(missing.contains("초점 확보"))
        trial.put("physicalIds", JSONArray().put("2").put("4"))
            .put("afModes", JSONArray().put(android.hardware.camera2.CaptureResult.CONTROL_AF_MODE_CONTINUOUS_VIDEO))
            .put("afStateCounts", JSONObject().put("2", 8).put("6", 2))
        val report = TrialResultText.format(trial, JSONObject().put("averageFps", 27.1).put("maxGapUs", 90000).put("frames", 270))
        assertTrue(report.contains("2, 4"))
        assertTrue(report.contains("연속 동영상 AF"))
        assertTrue(report.contains("초점 확보 8회"))
        assertTrue(report.contains("초점 미확보 2회"))
    }
}
