package com.naqistudio.app.core.util

import java.io.InputStream
import java.security.MessageDigest

/**
 * Streaming SHA-256 calculator so large ONNX files (60-250 MB+) never spike RAM.
 */
object Sha256Verifier {
    private const val BUFFER_SIZE = 64 * 1024

    fun computeHex(inputStream: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        inputStream.use { stream ->
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString(separator = "") { "%02x".format(it) }
    }

    fun matches(actualHex: String, expectedHex: String): Boolean {
        return actualHex.equals(expectedHex.trim(), ignoreCase = true)
    }
}
