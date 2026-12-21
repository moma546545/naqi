package com.naqistudio.app

import com.naqistudio.app.core.util.CheckpointStore
import com.naqistudio.app.core.util.ProcessingCheckpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class CheckpointStoreTest {

    @Test
    fun savesLoadsAndClearsCheckpointAtomically() {
        val tempDir = Files.createTempDirectory("naqi_ckpt_").toFile()
        try {
            val store = CheckpointStore(tempDir)
            val ckpt = ProcessingCheckpoint(
                jobId = "song_01",
                sourceUri = "content://media/audio/1",
                modelId = "uvr_mdx_net_voc_ft",
                modelSha256 = "a".repeat(64),
                totalChunks = 10,
                lastCompletedChunkIndex = 4,
                sampleRateHz = 44100,
                channels = 2,
                totalFrames = 2646000L,
                updatedAtEpochMs = 123456L
            )
            store.save(ckpt)
            val loaded = store.load("song_01")
            assertEquals(ckpt, loaded)
            assertFalse(loaded!!.isComplete)

            val doneCkpt = ckpt.copy(lastCompletedChunkIndex = 9)
            store.save(doneCkpt)
            assertTrue(store.load("song_01")!!.isComplete)

            store.clear("song_01")
            assertNull(store.load("song_01"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
