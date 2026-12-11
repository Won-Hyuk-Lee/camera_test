package com.example.camera2study.util

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Uses presentation timestamps of the saved trial, including recordings with reordered video frames. */
internal object TrialVideoMetrics {
    private val worker = Executors.newSingleThreadExecutor()

    fun schedule(context: Context, id: String, path: String, uri: String) {
        worker.execute { result(context, id, path, uri, measure = true) }
    }

    @Synchronized fun result(context: Context, id: String, path: String, uri: String, measure: Boolean): JSONObject? {
        val dir = File(context.filesDir, "trial_video_metrics")
        val cache = AtomicFile(File(dir, "$id.json"))
        if (cache.baseFile.isFile) {
            runCatching { cache.openRead().bufferedReader().use { JSONObject(it.readText()) } }.getOrNull()?.let { return it }
        }
        if (!measure) return null
        val extractor = MediaExtractor()
        val stats = try {
            if (path.isNotBlank()) extractor.setDataSource(path)
            else extractor.setDataSource(context, Uri.parse(uri), null)
            val video = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return null
            extractor.selectTrack(video)
            val pts = ArrayList<Long>()
            while (extractor.sampleTime >= 0) {
                if (pts.size >= 4096) return null // A trial is limited to 10 seconds at 30 or 60 FPS.
                pts.add(extractor.sampleTime)
                if (!extractor.advance()) break
            }
            val timeline = VideoTimeline.analyze(pts.toLongArray(), 0L, true)
            val spanUs = timeline.lastUs - timeline.firstUs
            if (timeline.samples < 2 || spanUs <= 0) return null
            JSONObject().put("frames", timeline.samples).put("maxGapUs", timeline.maxGapUs)
                .put("averageFps", (timeline.samples - 1) * 1_000_000.0 / spanUs)
        } catch (_: Exception) { return null }
        finally { extractor.release() }
        runCatching {
            dir.mkdirs()
            val stream = cache.startWrite()
            try { stream.write(stats.toString().toByteArray()); cache.finishWrite(stream) }
            catch (e: Exception) { cache.failWrite(stream); throw e }
        }
        return stats
    }
}
