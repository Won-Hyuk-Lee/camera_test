package com.example.camera2study.util

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/** One callback per trial binding. Only results delivered during recording are counted. */
internal class LensFocusTrial : CameraCaptureSession.CaptureCallback() {
    private var collecting = false
    private var results = 0
    private val physicalIds = linkedSetOf<String>()
    private val afModes = linkedSetOf<Int>()
    private val afStates = mutableMapOf<Int, Int>()

    @Synchronized fun start() { collecting = true }

    @Synchronized override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
        if (!collecting) return
        results++
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)?.let { physicalIds.add(it) }
        }
        result.get(CaptureResult.CONTROL_AF_MODE)?.let { afModes.add(it) }
        result.get(CaptureResult.CONTROL_AF_STATE)?.let { afStates[it] = (afStates[it] ?: 0) + 1 }
    }

    @Synchronized fun finish(): JSONObject {
        collecting = false
        val states = JSONObject()
        afStates.forEach { (key, count) -> states.put(key.toString(), count) }
        return JSONObject().put("captureResults", results).put("physicalIds", JSONArray(physicalIds))
            .put("afModes", JSONArray(afModes)).put("afStateCounts", states)
    }
}

internal object TrialResultText {
    private const val unavailable = "기기에서 정보 미제공"

    fun format(trial: JSONObject, media: JSONObject?): String = buildString {
        append("렌즈·초점 시험 결과\n")
        append(if (trial.optBoolean("back")) "후면" else "전면")
        append(" · 선택 카메라 ID ").append(trial.optString("cameraId").ifBlank { unavailable })
        append("\n요청 ").append("%.2f×".format(trial.optDouble("requestedZoom")))
        append(" (선택 렌즈 기준) · ").append(trial.optString("quality")).append(" · ").append(trial.optInt("fps")).append(" FPS")
        if (media != null) {
            append("\n저장 영상 평균 %.1f FPS · %d프레임".format(media.getDouble("averageFps"), media.getInt("frames")))
            append("\n가장 긴 프레임 간격 %.1f ms".format(media.getLong("maxGapUs") / 1000.0))
        } else append("\n저장 영상 FPS·간격: 측정값 없음")

        val ids = trial.optJSONArray("physicalIds") ?: JSONArray()
        append("\n실제 물리 렌즈 ID: ").append((0 until ids.length()).joinToString(", ") { ids.getString(it) }.ifBlank { unavailable })
        val modes = trial.optJSONArray("afModes") ?: JSONArray()
        append("\nAF 모드: ").append((0 until modes.length()).joinToString(", ") {
            when (val mode = modes.getInt(it)) {
                CaptureResult.CONTROL_AF_MODE_OFF -> "꺼짐"
                CaptureResult.CONTROL_AF_MODE_CONTINUOUS_VIDEO -> "연속 동영상 AF"
                CaptureResult.CONTROL_AF_MODE_CONTINUOUS_PICTURE -> "연속 사진 AF"
                CaptureResult.CONTROL_AF_MODE_AUTO -> "자동"
                CaptureResult.CONTROL_AF_MODE_MACRO -> "매크로"
                CaptureResult.CONTROL_AF_MODE_EDOF -> "확장 피사계 심도"
                else -> "모드 $mode"
            }
        }.ifBlank { unavailable })
        val counts = trial.optJSONObject("afStateCounts") ?: JSONObject()
        val states = counts.keys().asSequence().sorted().joinToString(" · ") { key ->
            val name = when (key.toIntOrNull()) {
                CaptureResult.CONTROL_AF_STATE_INACTIVE -> "비활성"
                CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN, CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN -> "초점 탐색"
                CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED -> "초점 확보"
                CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED -> "초점 미확보"
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED -> "초점 잠김"
                CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED -> "초점 미확보 잠김"
                else -> "상태 $key"
            }
            "$name ${counts.getInt(key)}회"
        }
        append("\nAF 상태 관측: ").append(states.ifBlank { unavailable })
    }
}
