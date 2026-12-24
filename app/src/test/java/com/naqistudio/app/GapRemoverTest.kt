package com.naqistudio.app

import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.GapHistory
import com.naqistudio.app.ml.vad.GapRemoverEngine
import com.naqistudio.app.ml.vad.KeepSegment
import com.naqistudio.app.ml.vad.RmsEnergyDetector
import com.naqistudio.app.ml.vad.SegmentAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GapRemoverTest {

    @Test
    fun detectsLongMusicGapWhilePreservingShortBreathPause() {
        val frameMs = 100
        // 0..1s voice (-15 dB), 1.0..1.4s short breath (-60 dB), 1.4..2.4s voice (-15 dB),
        // 2.4..5.4s long music-only gap (-60 dB), 5.4..6.4s voice (-15 dB)
        val totalFrames = 64
        val dbs = FloatArray(totalFrames) { i ->
            when (i) {
                in 0..9 -> -15f
                in 10..13 -> -60f
                in 14..23 -> -15f
                in 24..53 -> -60f
                else -> -15f
            }
        }
        val config = GapDetectorConfig(
            openDb = -34f,
            closeDb = -42f,
            minGapMs = 1500L,
            paddingBeforeMs = 100L,
            paddingAfterMs = 100L,
            preserveBreaths = true,
            maxBreathMs = 600L
        )
        val segments = RmsEnergyDetector.detectSegments(dbs, frameMs, totalDurationMs = 6400L, config = config)
        val cuts = segments.filter { it.action == SegmentAction.CUT }

        assertEquals("Only the single long gap should be cut", 1, cuts.size)
        assertTrue("Long cut should be >= 2000ms", cuts.first().durationMs >= 2000L)
    }

    @Test
    fun undoRedoRestoresManualToggleEdits() {
        val initial = listOf(
            KeepSegment(0L, 1000L, SegmentAction.KEEP),
            KeepSegment(1000L, 4000L, SegmentAction.CUT)
        )
        val history = GapHistory(initial)
        assertFalse(history.canUndo)

        history.toggleSegmentAt(1)
        assertEquals(SegmentAction.KEEP, history.current[1].action)
        assertTrue(history.canUndo)

        history.undo()
        assertEquals(SegmentAction.CUT, history.current[1].action)
        assertTrue(history.canRedo)

        history.redo()
        assertEquals(SegmentAction.KEEP, history.current[1].action)
    }

    @Test
    fun synchronizedRenderProducesIdenticalLengthsAcrossVocalsAndInstrumental() {
        val voc = File.createTempFile("naqi_voc_", ".wav")
        val inst = File.createTempFile("naqi_inst_", ".wav")
        val vocOut = File.createTempFile("naqi_voc_out_", ".wav")
        val instOut = File.createTempFile("naqi_inst_out_", ".wav")
        try {
            val sr = 16000
            val totalFrames = sr * 4 // 4 seconds
            val tone = FloatArray(totalFrames * 2) { 0.25f }
            com.naqistudio.app.core.audio.WavWriter(voc, sr, 2).use { it.writeSamples(tone) }
            com.naqistudio.app.core.audio.WavWriter(inst, sr, 2).use { it.writeSamples(tone) }

            val segments = listOf(
                KeepSegment(0L, 1000L, SegmentAction.KEEP),
                KeepSegment(1000L, 2500L, SegmentAction.CUT),
                KeepSegment(2500L, 4000L, SegmentAction.KEEP)
            )
            GapRemoverEngine.renderWavWithSegments(voc, vocOut, segments, crossfadeMs = 20L)
            GapRemoverEngine.renderWavWithSegments(inst, instOut, segments, crossfadeMs = 20L)

            val vocHdr = AudioGainUtils.readWavHeader(vocOut)
            val instHdr = AudioGainUtils.readWavHeader(instOut)
            assertEquals(vocHdr.totalFrames, instHdr.totalFrames)
            assertEquals((sr * 2.5).toLong(), vocHdr.totalFrames)
        } finally {
            listOf(voc, inst, vocOut, instOut).forEach { it.delete() }
        }
    }

    @Test
    fun selectedGapSegmentsAndStatsSupportCutMuteAndSpeedUp() {
        val list = listOf(
            KeepSegment(0L, 1000L, SegmentAction.KEEP),
            KeepSegment(1000L, 3000L, SegmentAction.CUT),
            KeepSegment(3000L, 5000L, SegmentAction.MUTE),
            KeepSegment(5000L, 9000L, SegmentAction.SPEED_UP)
        )
        val gaps = GapRemoverEngine.selectedGapSegments(list)
        assertEquals(3, gaps.size)

        val stats = GapRemoverEngine.computeStats(list, speedUpFactor = 2.0f)
        assertEquals(3, stats.gapCount)
        // CUT removes 2000ms, MUTE removes 0ms, SPEED_UP 2x on 4000ms removes 2000ms => 4000ms total
        assertEquals(4000L, stats.totalRemovedMs)
        assertEquals(5000L, stats.keptDurationMs)
    }

    @Test
    fun muteOnlyTimelinePreservesFullLengthAndDetectsReencodeNeed() {
        val list = listOf(
            KeepSegment(0L, 1000L, SegmentAction.KEEP),
            KeepSegment(1000L, 2500L, SegmentAction.CUT),
            KeepSegment(2500L, 4000L, SegmentAction.MUTE)
        )
        val muteOnly = GapRemoverEngine.toFullDurationMuteOnly(list)
        assertEquals(SegmentAction.KEEP, muteOnly[1].action)
        assertEquals(SegmentAction.MUTE, muteOnly[2].action)
        assertTrue(GapRemoverEngine.requiresVideoReencode(list))
        assertFalse(GapRemoverEngine.requiresVideoReencode(listOf(KeepSegment(0L, 1000L, SegmentAction.MUTE))))
        assertTrue(GapRemoverEngine.requiresVideoReencode(emptyList(), tempo = 1.25f))
    }

    @Test
    fun dualStemDetectorCutsLoudMusicInterludeWithReverbBleed() {
        val frameMs = 100
        // 0..1s real singing (vocals -12 dB over inst -14 dB)
        // 1..4s loud music solo with reverb bleed (vocals -24 dB, inst -10 dB => ratio -14 dB < -6 dB!)
        // 4..5s real singing again (vocals -12 dB over inst -14 dB)
        val vocDb = FloatArray(50) { if (it in 10..39) -24f else -12f }
        val instDb = FloatArray(50) { if (it in 10..39) -10f else -14f }

        val config = GapDetectorConfig(
            openDb = -34f,
            closeDb = -42f,
            minGapMs = 1500L,
            paddingBeforeMs = 100L,
            paddingAfterMs = 100L,
            preserveBreaths = false,
            useDualStemRatio = true,
            vocalOverInstMinDb = -6f
        )

        val dualSegs = RmsEnergyDetector.detectSegmentsDual(vocDb, instDb, frameMs, 5000L, config)
        val dualCuts = dualSegs.filter { it.action == SegmentAction.CUT }
        assertEquals("Dual detector should mark reverb-bleed solo as CUT", 1, dualCuts.size)

        val keptPreview = GapRemoverEngine.keptPreviewSegments(dualSegs)
        assertTrue(keptPreview.none { it.action == SegmentAction.CUT })

        // Single-stem detector misses it because bleed (-24 dB) > openDb (-34 dB)
        val singleSegs = RmsEnergyDetector.detectSegments(vocDb, frameMs, 5000L, config.copy(useDualStemRatio = false))
        assertTrue(singleSegs.none { it.action == SegmentAction.CUT })
    }

    @Test
    fun masteringNormalizesLevelAndAppliesSmoothFadeInOut() {
        val wav = File.createTempFile("naqi_master_", ".wav")
        try {
            val sr = 16000
            val frames = sr * 2
            val quiet = FloatArray(frames * 2) { 0.05f } // ~ -26 dBFS
            com.naqistudio.app.core.audio.WavWriter(wav, sr, 2).use { it.writeSamples(quiet) }

            val (rmsBefore, peakBefore) = AudioGainUtils.measureWavRmsAndPeak(wav)
            GapRemoverEngine.applyMasteringToWavInPlace(wav, targetRmsDb = -14f, fadeInMs = 200L, fadeOutMs = 200L)
            val (rmsAfter, peakAfter) = AudioGainUtils.measureWavRmsAndPeak(wav)

            assertTrue("Mastering should boost quiet audio RMS ($rmsBefore -> $rmsAfter)", rmsAfter > rmsBefore + 6f)
            assertTrue("Mastering must keep peak <= 0.96 (was $peakAfter)", peakAfter <= 0.96f)
            assertTrue("Peak should increase safely ($peakBefore -> $peakAfter)", peakAfter > peakBefore)
        } finally {
            wav.delete()
        }
    }

    @Test
    fun wsolaSpeedUpShortensDurationWhileKeepingWaveEnergyAndContinuity() {
        val sr = 16000
        val frames = sr * 2 // 2.0s sine wave @ 220Hz
        val input = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val s = (0.4 * kotlin.math.sin(2.0 * kotlin.math.PI * 220.0 * f / sr)).toFloat()
            input[f * 2] = s
            input[f * 2 + 1] = s
        }
        val sped = GapRemoverEngine.timeCompressPreservePitch(input, channels = 2, sampleRateHz = sr, factor = 2.0f)
        val outFrames = sped.size / 2
        assertTrue("Expected ~1.0s output, got $outFrames frames", outFrames in (sr * 0.90).toInt()..(sr * 1.10).toInt())
        val peak = AudioGainUtils.measurePeak(sped)
        assertTrue("Output peak should remain strong and bounded (was $peak)", peak in 0.25f..1.0f)
    }

    @Test
    fun resizeSegmentEdgeKeepsTimelineContiguousWithUndo() {
        val history = GapHistory(
            listOf(
                KeepSegment(0L, 1000L, SegmentAction.KEEP),
                KeepSegment(1000L, 3000L, SegmentAction.CUT),
                KeepSegment(3000L, 5000L, SegmentAction.KEEP)
            )
        )
        val resized = history.resizeSegmentEdge(index = 1, moveStart = true, newMs = 1500L)
        assertEquals(1500L, resized[0].endMs)
        assertEquals(1500L, resized[1].startMs)
        val undone = history.undo()
        assertEquals(1000L, undone[1].startMs)
    }

    @Test
    fun waveformExtractorCachesAndReloadsPeaks() {
        val wav = File.createTempFile("naqi_pk_", ".wav")
        val cache = File.createTempFile("naqi_pk_", ".bin")
        cache.delete()
        try {
            val sr = 8000
            val tone = FloatArray(sr * 2) { 0.3f }
            com.naqistudio.app.core.audio.WavWriter(wav, sr, 2).use { it.writeSamples(tone) }
            val first = com.naqistudio.app.core.audio.WaveformExtractor.extractPeaks(wav, targetBars = 64, cacheFile = cache)
            assertTrue(cache.exists())
            val cached = com.naqistudio.app.core.audio.WaveformExtractor.loadPeaksCache(cache, expectedBars = 64)
            assertEquals(first.size, cached!!.size)
            assertEquals(first[10], cached[10], 1e-5f)
        } finally {
            wav.delete()
            cache.delete()
        }
    }

    @Test
    fun wav24BitSupportsPeakGapDetectionAndRender() {
        val wav24 = File.createTempFile("naqi_24_", ".wav")
        val out16 = File.createTempFile("naqi_24_out_", ".wav")
        try {
            val sr = 8000
            val samples = FloatArray(sr * 2 * 2) { idx ->
                val frame = idx / 2
                if (frame in (sr / 2) until (sr * 3 / 2)) 0f else 0.5f
            }
            com.naqistudio.app.core.audio.WavWriter(
                wav24, sr, 2, com.naqistudio.app.core.audio.WavWriter.Format.PCM_24
            ).use { it.writeSamples(samples) }

            val peak = AudioGainUtils.measureWavPeak(wav24)
            assertEquals(0.5f, peak, 0.02f)

            val segs = GapRemoverEngine.analyzeVocalsWav(
                wav24, GapDetectorConfig(minGapMs = 500L, preserveBreaths = false, useDualStemRatio = false), frameMs = 50
            )
            assertTrue("Expected a detected cut in 24-bit WAV", segs.any { it.action == SegmentAction.CUT })

            GapRemoverEngine.renderWavWithSegments(
                wav24, out16, listOf(KeepSegment(0L, 2000L, SegmentAction.KEEP)), crossfadeMs = 10L
            )
            val outHdr = AudioGainUtils.readWavHeader(out16)
            assertEquals((sr * 2).toLong(), outHdr.totalFrames)
        } finally {
            wav24.delete()
            out16.delete()
        }
    }

    @Test
    fun mixerStateRoutesExtraStemSoloMuteCorrectly() {
        val st = com.naqistudio.app.core.audio.MixerState(
            vocalsGain = 1.0f,
            stemGains = mapOf("drums" to 0.8f, "bass" to 1.2f, "other" to 0.5f),
            stemMuted = setOf("other"),
            stemSolo = setOf("drums")
        )
        assertTrue(st.usesExtraStemMix(hasExtraStems = true))
        assertEquals(0f, st.effectiveVocalsGain(), 1e-6f)
        assertEquals(0.8f, st.effectiveStemGain("drums"), 1e-6f)
        assertEquals(0f, st.effectiveStemGain("bass"), 1e-6f)
        assertEquals(0f, st.effectiveStemGain("other"), 1e-6f)
    }

    @Test
    fun multiStemSynchronizedMixProducesExactDuration() {
        val s1 = File.createTempFile("naqi_ms1_", ".wav")
        val s2 = File.createTempFile("naqi_ms2_", ".wav")
        val s3 = File.createTempFile("naqi_ms3_", ".wav")
        val out = File.createTempFile("naqi_ms_out_", ".wav")
        try {
            val sr = 8000
            val tone = FloatArray(sr * 3 * 2) { 0.2f }
            listOf(s1, s2, s3).forEach { f ->
                com.naqistudio.app.core.audio.WavWriter(f, sr, 2).use { it.writeSamples(tone) }
            }
            val segs = listOf(
                KeepSegment(0L, 1000L, SegmentAction.KEEP),
                KeepSegment(1000L, 2000L, SegmentAction.CUT),
                KeepSegment(2000L, 3000L, SegmentAction.KEEP)
            )
            GapRemoverEngine.renderSynchronizedMultiStemMix(
                stems = listOf(s1 to 1.0f, s2 to 0.5f, s3 to 0.7f),
                outputMixWav = out,
                segments = segs,
                crossfadeMs = 10L
            )
            assertEquals((sr * 2).toLong(), AudioGainUtils.readWavHeader(out).totalFrames)
        } finally {
            listOf(s1, s2, s3, out).forEach { it.delete() }
        }
    }

    @Test
    fun loudnessMeterAndThreeBandEqAndAutoDuckingWorkCleanly() {
        val voc = File.createTempFile("naqi_dk_v_", ".wav")
        val inst = File.createTempFile("naqi_dk_i_", ".wav")
        val out = File.createTempFile("naqi_dk_o_", ".wav")
        try {
            val sr = 16000
            val frames = sr * 2
            val vSamples = FloatArray(frames * 2) { idx ->
                val f = idx / 2
                if (f < sr) (0.5 * kotlin.math.sin(2.0 * kotlin.math.PI * 440.0 * f / sr)).toFloat() else 0f
            }
            val iSamples = FloatArray(frames * 2) { idx ->
                val f = idx / 2
                (0.4 * kotlin.math.sin(2.0 * kotlin.math.PI * 220.0 * f / sr)).toFloat()
            }
            com.naqistudio.app.core.audio.WavWriter(voc, sr, 2).use { it.writeSamples(vSamples) }
            com.naqistudio.app.core.audio.WavWriter(inst, sr, 2).use { it.writeSamples(iSamples) }

            val (lufs, peak) = com.naqistudio.app.core.audio.LoudnessMeter.measureWavLufsAndPeak(inst)
            assertTrue("Expected realistic LUFS in -30..0, got $lufs", lufs in -30f..0f)
            assertTrue("Expected peak ~0.4, got $peak", peak in 0.35f..0.45f)

            val flatEq = com.naqistudio.app.core.audio.ThreeBandEq(sr, 2, com.naqistudio.app.core.audio.EqSettings())
            val copy = iSamples.copyOf()
            flatEq.processInterleavedInPlace(copy)
            assertEquals(iSamples[100], copy[100], 1e-6f)

            val boostEq = com.naqistudio.app.core.audio.ThreeBandEq(sr, 2, com.naqistudio.app.core.audio.EqSettings(bassDb = 4f))
            boostEq.processInterleavedInPlace(copy)
            assertTrue(AudioGainUtils.measurePeak(copy) > AudioGainUtils.measurePeak(iSamples))

            GapRemoverEngine.applyAutoDuckingWav(voc, inst, out, duckDb = -12f, thresholdDb = -30f)
            assertEquals(frames.toLong(), AudioGainUtils.readWavHeader(out).totalFrames)
            assertTrue(AudioGainUtils.measureWavPeak(out) <= 0.45f)
        } finally {
            listOf(voc, inst, out).forEach { it.delete() }
        }
    }

    @Test
    fun exportProfilesAndSemitoneConversionRoundTripCleanly() {
        assertEquals(1.0f, com.naqistudio.app.core.audio.ExportProfile.semitonesToPitchRatio(0), 1e-5f)
        assertEquals(2.0f, com.naqistudio.app.core.audio.ExportProfile.semitonesToPitchRatio(12), 1e-4f)
        assertEquals(0.5f, com.naqistudio.app.core.audio.ExportProfile.semitonesToPitchRatio(-12), 1e-4f)
        assertEquals(3, com.naqistudio.app.core.audio.ExportProfile.pitchRatioToSemitones(
            com.naqistudio.app.core.audio.ExportProfile.semitonesToPitchRatio(3)
        ))
        assertEquals("mix_ogg_96", com.naqistudio.app.core.audio.ExportProfile.WHATSAPP.formatId)
        assertTrue(com.naqistudio.app.core.audio.ExportProfile.KARAOKE.muteVocalsForKaraoke)
    }
}
