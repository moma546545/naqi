package com.naqistudio.app.ml.offline

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure Kotlin mixed-radix Cooley-Tukey FFT/iFFT + PyTorch-compatible periodic Hann STFT/iSTFT.
 * Supports exact UVR MDX-Net sizes (`n_fft = 7680 = 3*5*512`, `5120 = 5*1024`, `6144 = 3*2048`)
 * plus any power of 2 — with ZERO NDK, CMake, or KissFFT native build dependencies.
 */
class MdxFft(val nFft: Int) {

    init {
        var rem = nFft
        require(nFft >= 16) { "nFft must be >= 16" }
        while (rem % 2 == 0) rem /= 2
        while (rem % 3 == 0) rem /= 3
        while (rem % 5 == 0) rem /= 5
        require(rem == 1) { "Unsupported nFft=$nFft (factors must be 2, 3, 5)" }
    }

    val hannWindow = FloatArray(nFft) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / nFft))).toFloat()
    }

    private val workRe = FloatArray(nFft)
    private val workIm = FloatArray(nFft)

    // Reusable scratch per decomposition depth (max factor depth for 7680 is small)
    private val subRePool = Array(4) { FloatArray(nFft) }
    private val subImPool = Array(4) { FloatArray(nFft) }

    // Precomputed twiddle tables for radix-2 stages up to max power-of-2 factor
    private val pow2Max: Int = run {
        var t = nFft
        while (t % 3 == 0) t /= 3
        while (t % 5 == 0) t /= 5
        t
    }
    private val pow2BitRev = IntArray(pow2Max)
    private val pow2Cos = FloatArray(pow2Max / 2)
    private val pow2Sin = FloatArray(pow2Max / 2)

    init {
        val bits = Integer.numberOfTrailingZeros(pow2Max)
        for (i in 0 until pow2Max) {
            pow2BitRev[i] = Integer.reverse(i) ushr (32 - bits)
        }
        for (k in 0 until pow2Max / 2) {
            val angle = -2.0 * PI * k / pow2Max
            pow2Cos[k] = cos(angle).toFloat()
            pow2Sin[k] = sin(angle).toFloat()
        }
    }

    /** In-place forward complex FFT of length [nFft]. */
    fun fft(re: FloatArray, im: FloatArray) {
        mixedRadix(re, im, nFft, inverse = false, depth = 0)
    }

    /** In-place inverse complex FFT of length [nFft] (includes 1/nFft normalization). */
    fun ifft(re: FloatArray, im: FloatArray) {
        mixedRadix(re, im, nFft, inverse = true, depth = 0)
        val inv = 1.0f / nFft
        for (i in 0 until nFft) {
            re[i] *= inv
            im[i] *= inv
        }
    }

    /**
     * Reflect-padded forward STFT matching `torch.stft(..., center=True, pad_mode='reflect',
     * window=torch.hann_window(n_fft, periodic=True))` and writing directly into MDX-Net's
     * `[1, 4, dimF, dimT]` tensor layout:
     * plane 0 = L.re, plane 1 = L.im, plane 2 = R.re, plane 3 = R.im.
     */
    fun stftToMdxTensor(
        left: FloatArray,
        right: FloatArray,
        startOffset: Int,
        chunkLen: Int,
        hop: Int,
        dimF: Int,
        dimT: Int,
        outTensor: FloatArray
    ) {
        val pad = nFft / 2
        val planeStride = dimF * dimT
        for (t in 0 until dimT) {
            val centerBase = t * hop - pad
            // Left channel
            for (i in 0 until nFft) {
                val src = reflectIndex(centerBase + i, chunkLen)
                workRe[i] = left[startOffset + src] * hannWindow[i]
                workIm[i] = 0f
            }
            fft(workRe, workIm)
            var idx0 = t
            var idx1 = planeStride + t
            for (f in 0 until dimF) {
                outTensor[idx0] = workRe[f]
                outTensor[idx1] = workIm[f]
                idx0 += dimT
                idx1 += dimT
            }

            // Right channel
            for (i in 0 until nFft) {
                val src = reflectIndex(centerBase + i, chunkLen)
                workRe[i] = right[startOffset + src] * hannWindow[i]
                workIm[i] = 0f
            }
            fft(workRe, workIm)
            var idx2 = 2 * planeStride + t
            var idx3 = 3 * planeStride + t
            for (f in 0 until dimF) {
                outTensor[idx2] = workRe[f]
                outTensor[idx3] = workIm[f]
                idx2 += dimT
                idx3 += dimT
            }
        }
    }

    /**
     * Inverse STFT from MDX-Net `[1, 4, dimF, dimT]` output back into stereo float arrays
     * of length [chunkLen], normalizing by the accumulated Hann squared window energy.
     */
    fun istftFromMdxTensor(
        inTensor: FloatArray,
        chunkLen: Int,
        hop: Int,
        dimF: Int,
        dimT: Int,
        outLeft: FloatArray,
        outRight: FloatArray,
        winSumBuf: FloatArray
    ) {
        val pad = nFft / 2
        val paddedLen = chunkLen + nFft
        val planeStride = dimF * dimT
        java.util.Arrays.fill(winSumBuf, 0, paddedLen, 0f)
        // Accumulate into temporary padded arrays via chunked direct write (re-using caller buffers? keep small local or offset!)
        val padL = FloatArray(paddedLen)
        val padR = FloatArray(paddedLen)

        for (t in 0 until dimT) {
            val pos = t * hop
            // Left Hermitian reconstruction
            workRe.fill(0f)
            workIm.fill(0f)
            var idx0 = t
            var idx1 = planeStride + t
            for (f in 0 until dimF) {
                val rr = inTensor[idx0]
                val ii = inTensor[idx1]
                workRe[f] = rr
                workIm[f] = ii
                if (f in 1 until nFft / 2) {
                    val mir = nFft - f
                    workRe[mir] = rr
                    workIm[mir] = -ii
                }
                idx0 += dimT
                idx1 += dimT
            }
            ifft(workRe, workIm)
            for (i in 0 until nFft) {
                val w = hannWindow[i]
                padL[pos + i] += workRe[i] * w
                winSumBuf[pos + i] += w * w
            }

            // Right Hermitian reconstruction
            workRe.fill(0f)
            workIm.fill(0f)
            var idx2 = 2 * planeStride + t
            var idx3 = 3 * planeStride + t
            for (f in 0 until dimF) {
                val rr = inTensor[idx2]
                val ii = inTensor[idx3]
                workRe[f] = rr
                workIm[f] = ii
                if (f in 1 until nFft / 2) {
                    val mir = nFft - f
                    workRe[mir] = rr
                    workIm[mir] = -ii
                }
                idx2 += dimT
                idx3 += dimT
            }
            ifft(workRe, workIm)
            for (i in 0 until nFft) {
                padR[pos + i] += workRe[i] * hannWindow[i]
            }
        }

        for (i in 0 until chunkLen) {
            val ws = winSumBuf[pad + i]
            if (ws > 1e-6f) {
                outLeft[i] = padL[pad + i] / ws
                outRight[i] = padR[pad + i] / ws
            } else {
                outLeft[i] = 0f
                outRight[i] = 0f
            }
        }
    }

    private fun reflectIndex(idx: Int, len: Int): Int {
        if (len <= 1) return 0
        var i = idx
        val period = 2 * (len - 1)
        if (i < 0) i = -i
        if (i >= len) {
            i %= period
            if (i >= len) i = period - i
        }
        return i
    }

    private fun mixedRadix(re: FloatArray, im: FloatArray, n: Int, inverse: Boolean, depth: Int) {
        if (n <= 1) return
        if ((n and (n - 1)) == 0) {
            radix2Pow2(re, im, n, inverse)
            return
        }
        val radix = when {
            n % 3 == 0 -> 3
            n % 5 == 0 -> 5
            else -> 2
        }
        val m = n / radix
        val sRe = subRePool[depth]
        val sIm = subImPool[depth]
        val sign = if (inverse) 1.0 else -1.0

        // Copy decimated sub-arrays and recursively run length-m FFT
        val tempRe = FloatArray(m)
        val tempIm = FloatArray(m)
        for (p in 0 until radix) {
            for (k in 0 until m) {
                val src = k * radix + p
                tempRe[k] = re[src]
                tempIm[k] = im[src]
            }
            mixedRadix(tempRe, tempIm, m, inverse, depth + 1)
            val dstBase = p * m
            System.arraycopy(tempRe, 0, sRe, dstBase, m)
            System.arraycopy(tempIm, 0, sIm, dstBase, m)
        }

        // Combine radix-3 or radix-5 butterflies
        if (radix == 3) {
            val c1 = (-0.5).toFloat()
            val s1 = (sign * 0.8660254037844386).toFloat() // sin(2*pi/3)
            for (k in 0 until m) {
                val aRe = sRe[k]
                val aIm = sIm[k]

                val ang1 = sign * 2.0 * PI * k / n
                val w1r = cos(ang1).toFloat()
                val w1i = sin(ang1).toFloat()
                val b0r = sRe[m + k]
                val b0i = sIm[m + k]
                val bRe = b0r * w1r - b0i * w1i
                val bIm = b0r * w1i + b0i * w1r

                val ang2 = sign * 4.0 * PI * k / n
                val w2r = cos(ang2).toFloat()
                val w2i = sin(ang2).toFloat()
                val c0r = sRe[2 * m + k]
                val c0i = sIm[2 * m + k]
                val cRe = c0r * w2r - c0i * w2i
                val cIm = c0r * w2i + c0i * w2r

                val sumR = bRe + cRe
                val sumI = bIm + cIm
                val difR = bRe - cRe
                val difI = bIm - cIm

                re[k] = aRe + sumR
                im[k] = aIm + sumI
                val tR = aRe + c1 * sumR
                val tI = aIm + c1 * sumI
                re[k + m] = tR - s1 * difI
                im[k + m] = tI + s1 * difR
                re[k + 2 * m] = tR + s1 * difI
                im[k + 2 * m] = tI - s1 * difR
            }
        } else {
            // General radix-5 (or radix-2) DFT combine
            val xRe = FloatArray(radix)
            val xIm = FloatArray(radix)
            val wStepR = FloatArray(radix)
            val wStepI = FloatArray(radix)
            val angBase = sign * 2.0 * PI / radix
            for (q in 0 until radix) {
                wStepR[q] = cos(angBase * q).toFloat()
                wStepI[q] = sin(angBase * q).toFloat()
            }
            for (k in 0 until m) {
                for (p in 0 until radix) {
                    val ang = sign * 2.0 * PI * p * k / n
                    val wr = cos(ang).toFloat()
                    val wi = sin(ang).toFloat()
                    val vr = sRe[p * m + k]
                    val vi = sIm[p * m + k]
                    xRe[p] = vr * wr - vi * wi
                    xIm[p] = vr * wi + vi * wr
                }
                for (q in 0 until radix) {
                    var sumR = xRe[0]
                    var sumI = xIm[0]
                    for (p in 1 until radix) {
                        val idx = (p * q) % radix
                        val wr = wStepR[idx]
                        val wi = wStepI[idx]
                        sumR += xRe[p] * wr - xIm[p] * wi
                        sumI += xRe[p] * wi + xIm[p] * wr
                    }
                    re[k + q * m] = sumR
                    im[k + q * m] = sumI
                }
            }
        }
    }

    private fun radix2Pow2(re: FloatArray, im: FloatArray, n: Int, inverse: Boolean) {
        val useTable = n == pow2Max
        if (useTable) {
            for (i in 0 until n) {
                val j = pow2BitRev[i]
                if (j > i) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
        } else {
            val bits = Integer.numberOfTrailingZeros(n)
            for (i in 0 until n) {
                val j = Integer.reverse(i) ushr (32 - bits)
                if (j > i) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
        }
        val sign = if (inverse) 1.0 else -1.0
        var size = 2
        while (size <= n) {
            val half = size ushr 1
            val step = n / size
            for (i in 0 until n step size) {
                for (k in 0 until half) {
                    val wr: Float
                    val wi: Float
                    if (useTable) {
                        val ti = k * step
                        wr = pow2Cos[ti]
                        wi = if (inverse) -pow2Sin[ti] else pow2Sin[ti]
                    } else {
                        val ang = sign * 2.0 * PI * k / size
                        wr = cos(ang).toFloat()
                        wi = sin(ang).toFloat()
                    }
                    val a = i + k
                    val b = a + half
                    val br = re[b] * wr - im[b] * wi
                    val bi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - br
                    im[b] = im[a] - bi
                    re[a] += br
                    im[a] += bi
                }
            }
            size = size shl 1
        }
    }
}
