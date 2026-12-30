package fr.salon.tv.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Reads everything, but gives up beyond [max] bytes. Android 11 has no InputStream.readNBytes. */
fun InputStream.readUpTo(max: Int): ByteArray {
    val all = ByteArrayOutputStream()
    val part = ByteArray(16_384)
    while (true) {
        val n = read(part)
        if (n < 0) return all.toByteArray()
        if (all.size() + n > max) throw IOException("More than $max bytes")
        all.write(part, 0, n)
    }
}
