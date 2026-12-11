package com.example.camera2study.util

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Small atomic metadata files; video bytes are never rewritten or deleted here. */
object RecordingJournal {
    private var recovered = false
    @Volatile var recoveredInterruption = false
        private set
    val activePaths: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun directory(context: Context) = File(context.filesDir, "recording_sessions").apply { mkdirs() }

    @Synchronized fun recover(context: Context) {
        if (recovered) return
        recovered = true
        directory(context).listFiles()?.filter { it.extension == "json" }?.forEach { file ->
            runCatching {
                val session = JSONObject(AtomicFile(file).openRead().bufferedReader().use { it.readText() })
                if (session.optString("status") == "ACTIVE") {
                    recoveredInterruption = true
                    session.put("status", "INTERRUPTED").put("reason", "이전 프로세스에서 저장 완료를 확인하지 못했습니다")
                    val segments = session.getJSONArray("segments")
                    for (i in 0 until segments.length()) {
                        val segment = segments.getJSONObject(i)
                        if (segment.optString("status") == "RECORDING") segment.put("status", "CHECK")
                    }
                    save(context, session)
                }
            }.onFailure { Log.w("RecordingJournal", "Cannot inspect ${file.name}", it) }
        }
    }

    fun begin(context: Context, source: String, settings: String): JSONObject {
        recover(context)
        return JSONObject().put("id", "${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}")
            .put("schemaVersion", 5)
            .put("environment", JSONObject().put("manufacturer", android.os.Build.MANUFACTURER).put("model", android.os.Build.MODEL)
                .put("android", android.os.Build.VERSION.RELEASE).put("sdk", android.os.Build.VERSION.SDK_INT)
                .put("appVersion", runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()))
            .put("resourcesStart", resourceSnapshot(context))
            .put("startedAt", System.currentTimeMillis()).put("startedElapsed", android.os.SystemClock.elapsedRealtime())
            .put("source", source).put("settings", settings)
            .put("status", "ACTIVE").put("segments", JSONArray()).put("diagnostics", JSONArray()).also { save(context, it) }
    }

    fun diagnostic(context: Context, session: JSONObject, type: String, segment: Int, details: JSONObject = JSONObject()) {
        val events = session.optJSONArray("diagnostics") ?: JSONArray().also { session.put("diagnostics", it) }
        if (events.length() >= 240) {
            events.remove(0)
            session.put("droppedDiagnostics", session.optInt("droppedDiagnostics") + 1)
        }
        events.put(JSONObject().put("time", System.currentTimeMillis())
            .put("elapsedMs", (android.os.SystemClock.elapsedRealtime() - session.optLong("startedElapsed")).coerceAtLeast(0))
            .put("type", type).put("segment", segment).put("details", details))
        save(context, session)
    }

    fun audioSummary(session: JSONObject, summary: AudioHealthTimeline.Snapshot) {
        val intervals = JSONArray()
        summary.intervals.forEach { item ->
            intervals.put(JSONObject().put("state", item.state).put("startMs", item.startMs)
                .put("endMs", item.endMs).put("durationMs", item.durationMs).put("error", item.error))
        }
        session.put("audioSummary", JSONObject().put("enabled", summary.enabled).put("currentState", summary.currentState)
            .put("hadIssues", summary.hadIssues).put("issueCount", summary.issueCount)
            .put("issueDurationMs", summary.issueDurationMs).put("intervals", intervals)
            .put("droppedIntervals", summary.droppedIntervals))
    }

    fun segment(context: Context, session: JSONObject, path: String, name: String): JSONObject {
        val item = JSONObject().put("name", name).put("path", path).put("status", "RECORDING")
            .put("startedAt", System.currentTimeMillis()).put("durationMs", 0).put("bytes", 0)
        session.getJSONArray("segments").put(item)
        if (path.isNotBlank()) activePaths.add(path)
        save(context, session)
        return item
    }

    internal fun finishSegment(context: Context, session: JSONObject, item: JSONObject, duration: Long,
                      bytes: Long, error: String?, uri: String): SegmentVerification {
        activePaths.remove(item.optString("path"))
        item.put("durationMs", duration).put("uri", uri).put("endedAt", System.currentTimeMillis())
            .put("encodedBytes", bytes)
        val verification = measureFile(context, item)
        val problem = error ?: verification.problem ?: if (bytes <= 0 || duration <= 0) "유효한 영상 데이터가 없습니다" else null
        item.put("status", if (problem == null) "COMPLETE" else "CHECK")
            .put("error", problem.orEmpty()).put("fileVerification", verification.name)
        if (problem != null) session.put("filesNeedReview", true)
        save(context, session)
        return verification
    }

    fun finish(context: Context, session: JSONObject, error: String?, reason: String, stopMessage: String? = null) {
        session.put("resourcesEnd", resourceSnapshot(context))
            .put("status", when {
                error != null -> "ERROR"
                stopMessage != null -> "STOPPED"
                session.optBoolean("filesNeedReview") -> "CHECK"
                else -> "COMPLETE"
            })
            .put("reason", reason).put("stopMessage", stopMessage.orEmpty())
            .put("error", error ?: "").put("endedAt", System.currentTimeMillis())
        save(context, session)
    }

    fun resourceSnapshot(context: Context): JSONObject {
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        return JSONObject().put("time", System.currentTimeMillis())
            .put("freeBytes", (context.getExternalFilesDir(null) ?: context.filesDir).usableSpace)
            .put("thermalStatus", if (android.os.Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus else -1)
            .put("powerSave", pm.isPowerSaveMode)
            .put("batteryPercent", context.getSystemService(android.os.BatteryManager::class.java).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY))
    }
    fun sampleResources(context: Context, session: JSONObject) {
        val samples = session.optJSONArray("resourceSamples") ?: JSONArray().also { session.put("resourceSamples", it) }
        val last = if (samples.length() > 0) samples.getJSONObject(samples.length() - 1).optLong("time") else 0L
        if (System.currentTimeMillis() - last < 15_000L) return
        if (samples.length() >= 120) samples.remove(0)
        samples.put(resourceSnapshot(context))
    }
    private fun readVideoInfo(context: Context, item: JSONObject) {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            val path = item.optString("path")
            if (path.isNotBlank()) retriever.setDataSource(path)
            else retriever.setDataSource(context, android.net.Uri.parse(item.optString("uri")))
            val keys = mapOf("width" to 18, "height" to 19, "rotation" to 24, "durationMs" to 9, "frameCount" to 32, "captureFps" to 25)
            val result = JSONObject().put("hasVideo",
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
            keys.forEach { (name, key) -> retriever.extractMetadata(key)?.let { result.put(name, it) } }
            val duration = result.optDouble("durationMs", 0.0)
            val frames = result.optDouble("frameCount", 0.0)
            if (duration > 0 && frames > 0) result.put("averageFps", frames * 1000 / duration)
            item.put("actualVideo", result)
        } catch (_: Exception) { item.put("fileUnavailable", true) }
        finally { retriever.release() }
    }
    @Synchronized fun save(context: Context, session: JSONObject) {
        val atomic = AtomicFile(File(directory(context), "${session.getString("id")}.json"))
        var stream: java.io.FileOutputStream? = null
        try {
            stream = atomic.startWrite()
            stream.write(session.toString(2).toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            Log.e("RecordingJournal", "Recording diagnostics could not be saved", e)
        }
    }

    private fun measureFile(context: Context, item: JSONObject): SegmentVerification {
        val size = try {
            val path = item.optString("path")
            if (path.isNotBlank()) java.nio.file.Files.size(File(path).toPath())
            else item.optString("uri").takeIf { it.startsWith("content://") }?.let { value ->
                context.contentResolver.openFileDescriptor(android.net.Uri.parse(value), "r")?.use { it.statSize.takeIf { bytes -> bytes >= 0 } }
            }
        } catch (_: java.nio.file.NoSuchFileException) {
            item.put("bytes", 0).put("sizeKnown", false)
            return SegmentVerification.MISSING
        } catch (_: Exception) { null }
        item.put("bytes", size ?: 0).put("sizeKnown", size != null)
        return SegmentVerification.fromSize(size)
    }

    // Schema 4 copied the protective-stop reason into the segment even after a successful Finalize.
    // Interpret only unambiguous old records in memory; keep the original diagnostic file unchanged.
    private fun interpretLegacyStop(session: JSONObject) {
        if (session.optInt("schemaVersion") != 4 || session.optString("reason") != "resource_error") return
        val reason = session.optString("error")
        val events = session.optJSONArray("diagnostics") ?: return
        val files = session.getJSONArray("segments")
        if (reason.isBlank() || files.length() == 0) return
        val last = files.getJSONObject(files.length() - 1)
        if (last.optString("status") != "CHECK" || last.optString("error") != reason ||
            last.optString("fileVerification") != "VERIFIED" || last.optLong("bytes") <= 0 ||
            last.optLong("encodedBytes") <= 0 || last.optLong("durationMs") <= 0) return
        val finalized = (0 until events.length()).map { events.getJSONObject(it) }.lastOrNull {
            it.optString("type") == "segment_finalized" && it.optInt("segment") == files.length()
        }
        if (finalized?.optJSONObject("details")?.optInt("errorCode", -1) != 0) return
        last.put("status", "COMPLETE").put("error", "")
        session.put("status", "STOPPED").put("stopMessage", reason).put("error", "")
        session.put("filesNeedReview", (0 until files.length()).any { files.getJSONObject(it).optString("status") != "COMPLETE" })
    }

    fun latestTrialId(context: Context): String? = directory(context).listFiles().orEmpty()
        .filter { it.extension == "json" }.sortedByDescending { it.name }.firstOrNull { file ->
            runCatching { synchronized(this) {
                AtomicFile(file).openRead().bufferedReader().use { JSONObject(it.readText()).optString("source") == "test" }
            } }.getOrDefault(false)
        }?.nameWithoutExtension

    fun sessions(context: Context, limit: Int? = null, sessionId: String? = null): List<JSONObject> = directory(context).listFiles()
        ?.filter { it.extension == "json" && (sessionId == null || it.nameWithoutExtension == sessionId) }
        ?.sortedByDescending { it.name }?.let { files -> if (limit == null) files else files.take(limit.coerceAtLeast(0)) }?.mapNotNull {
            runCatching { synchronized(this) { JSONObject(AtomicFile(it).openRead().bufferedReader().use { reader -> reader.readText() }) }.also { session ->
                interpretLegacyStop(session)
                val files = session.getJSONArray("segments")
                for (index in 0 until files.length()) {
                    val item = files.getJSONObject(index)
                    if (item.optString("status") in setOf("COMPLETE", "CHECK")) readVideoInfo(context, item)
                    if (session.has("lensTrial") && index == 0 && item.optString("status") == "COMPLETE") {
                        TrialVideoMetrics.result(context, session.getString("id"), item.optString("path"), item.optString("uri"),
                            measure = sessionId != null)?.let { session.put("trialVideo", it) }
                    }
                }
            } }.getOrNull()
        }.orEmpty()
}
