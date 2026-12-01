package com.example.camera2study.util

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/** Compares decoded samples every quarter second over a user-selected, five-second window. */
internal object RepeatedFrameInspector {
    data class Report(val startMs: Long, val lastSampleMs: Long, val candidates: List<LongRange>)

    suspend fun inspect(file: File, positionMs: Long): Report {
        check(file.absolutePath !in RecordingJournal.activePaths) { "기록 중인 파일입니다" }
        val reader = MediaMetadataRetriever()
        var previous: Bitmap? = null
        try {
            reader.setDataSource(file.absolutePath)
            val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            require(duration > 0) { "영상 길이를 확인할 수 없습니다" }
            val start = positionMs.coerceIn(0L, (duration - 5000L).coerceAtLeast(0L))
            val end = minOf(start + 5000L, duration - 1)
            var runStart = start
            var lastSample = start
            val candidates = mutableListOf<LongRange>()
            fun closeRun() {
                if (lastSample - runStart >= 1000) candidates.add(runStart..lastSample)
            }
            var time = start
            while (true) {
                currentCoroutineContext().ensureActive()
                val frame = readSample(reader, time)
                val old = previous
                previous = frame
                if (old != null) {
                    try {
                        if (!old.sameAs(frame)) { closeRun(); runStart = time }
                    } finally { old.recycle() }
                }
                lastSample = time
                if (time == end) break
                time = minOf(time + 250L, end)
            }
            closeRun()
            return Report(start, lastSample, candidates)
        } finally {
            previous?.recycle()
            reader.release()
        }
    }

    private fun readSample(reader: MediaMetadataRetriever, ms: Long): Bitmap {
        val option = MediaMetadataRetriever.OPTION_CLOSEST
        if (Build.VERSION.SDK_INT >= 27) {
            return checkNotNull(reader.getScaledFrameAtTime(ms * 1000L, option, 96, 96)) { "화면을 읽을 수 없습니다" }
        }
        val original = checkNotNull(reader.getFrameAtTime(ms * 1000L, option)) { "화면을 읽을 수 없습니다" }
        return try {
            Bitmap.createScaledBitmap(original, 96, 96, true).also { if (it !== original) original.recycle() }
        } catch (error: Throwable) { original.recycle(); throw error }
    }
}
