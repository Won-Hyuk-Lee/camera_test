package com.example.camera2study

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import com.example.camera2study.util.RecordingJournal
import com.example.camera2study.util.VaultStorage
import java.io.File

@RunWith(AndroidJUnit4::class)
class StorageRegressionTest {
    @Test fun positiveRecorderStatisticsCannotHideEmptyOrMissingFile() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir, "segment-check").apply { mkdirs() }
        val file = File.createTempFile("empty", ".mp4", dir)
        val session = RecordingJournal.begin(ctx, "test", "storage regression")
        try {
            fun finalizeFile() = RecordingJournal.segment(ctx, session, file.path, file.name).also {
                RecordingJournal.finishSegment(ctx, session, it, 900, 1234, null, "")
            }
            val empty = finalizeFile()
            assertEquals("CHECK", empty.getString("status"))
            assertEquals("EMPTY", empty.getString("fileVerification"))
            assertTrue(file.delete())
            assertEquals("MISSING", finalizeFile().getString("fileVerification"))
            val unknown = RecordingJournal.segment(ctx, session, "", "unavailable.mp4")
            RecordingJournal.finishSegment(ctx, session, unknown, 900, 1234, null, "")
            assertEquals("UNKNOWN", unknown.getString("fileVerification"))
            RecordingJournal.finish(ctx, session, null, "test")
            assertEquals("CHECK", session.getString("status"))
        } finally {
            file.delete()
            File(RecordingJournal.directory(ctx), session.getString("id") + ".json").delete()
        }
    }

    @Test fun laterDeletionPreservesMeasuredBytesAndRecordingOutcome() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.filesDir, "private_vault").apply { mkdirs() }
        val file = File.createTempFile("history", ".mp4", dir)
        val session = RecordingJournal.begin(ctx, "test", "history regression")
        val id = session.getString("id")
        try {
            file.writeBytes(byteArrayOf(1, 2, 3))
            assertTrue(file in VaultStorage.files(ctx))
            val item = RecordingJournal.segment(ctx, session, file.path, file.name)
            RecordingJournal.finishSegment(ctx, session, item, 1000, 2, null, "")
            RecordingJournal.finish(ctx, session, null, "test")
            assertTrue(file.delete())
            val history = RecordingJournal.sessions(ctx, sessionId = id).single()
            val segment = history.getJSONArray("segments").getJSONObject(0)
            assertEquals("COMPLETE", history.getString("status"))
            assertEquals("COMPLETE", segment.getString("status"))
            assertEquals(3L, segment.getLong("bytes"))
        } finally {
            file.delete()
            File(RecordingJournal.directory(ctx), "$id.json").delete()
        }
    }
}
