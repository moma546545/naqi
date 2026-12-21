package com.naqistudio.app.core.dsp

import java.io.Closeable

/**
 * Abstraction allowing [StftProcessor] to run blazing-fast native KissFFT on Android
 * and pure-Kotlin DFT/FFT verification inside JVM unit tests.
 */
interface RealFftEngine : Closeable {
    val nFft: Int
    val bins: Int get() = nFft / 2 + 1
    fun forward(timeIn: FloatArray, realOut: FloatArray, imagOut: FloatArray)
    fun inverse(realIn: FloatArray, imagIn: FloatArray, timeOut: FloatArray)
}

/**
 * JNI wrapper over KissFFT (BSD-3-Clause).
 * Supports mixed-radix even FFT sizes required by real UVR MDX-Net models:
 * - `5120` = 2^10 * 5 (`UVR-MDX-NET-Inst_HQ_5`)
 * - `7680` = 2^9 * 3 * 5 (`UVR-MDX-NET-Voc_FT`, `Kim_Vocal_2`)
 */
class KissFftBridge(override val nFft: Int) : RealFftEngine {

    private var handle: Long = nativeCreate(nFft)

    init {
        require(nFft > 0 && nFft % 2 == 0) { "KissFFT real FFT requires positive even nFft (got $nFft)" }
        check(handle != 0L) { "Failed to allocate KissFFT handle for nFft=$nFft" }
    }

    override fun forward(timeIn: FloatArray, realOut: FloatArray, imagOut: FloatArray) {
        check(handle != 0L) { "KissFftBridge already closed" }
        nativeForward(handle, timeIn, realOut, imagOut)
    }

    override fun inverse(realIn: FloatArray, imagIn: FloatArray, timeOut: FloatArray) {
        check(handle != 0L) { "KissFftBridge already closed" }
        nativeInverse(handle, realIn, imagIn, timeOut)
    }

    override fun close() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    private external fun nativeCreate(nFft: Int): Long
    private external fun nativeForward(handle: Long, timeIn: FloatArray, realOut: FloatArray, imagOut: FloatArray)
    private external fun nativeInverse(handle: Long, realIn: FloatArray, imagIn: FloatArray, timeOut: FloatArray)
    private external fun nativeDestroy(handle: Long)

    companion object {
        init {
            System.loadLibrary("naqi_kissfft")
        }
    }
}
