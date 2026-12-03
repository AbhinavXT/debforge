package com.abhinavxt.debforge.domain

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Up to [limit] bytes. `InputStream.readNBytes` only exists from API 33 and minSdk is 30. */
fun InputStream.readUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8 * 1024)
    var total = 0
    while (total < limit) {
        val n = read(buf, 0, minOf(buf.size, limit - total))
        if (n < 0) break
        out.write(buf, 0, n)
        total += n
    }
    return out.toByteArray()
}
