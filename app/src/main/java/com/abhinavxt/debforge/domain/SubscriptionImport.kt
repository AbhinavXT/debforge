package com.abhinavxt.debforge.domain

import java.io.InputStream
import java.util.zip.ZipInputStream

/** Reads channel ids from a Google Takeout YouTube subscriptions export: subscriptions.csv, its JSON form, or a zip holding either. */
object SubscriptionImport {
    private const val MAX_BYTES = 8 * 1024 * 1024
    private val csvId = Regex("^\\s*\"?(UC[A-Za-z0-9_-]{22})\"?\\s*,")
    private val jsonId = Regex("\"channelId\"\\s*:\\s*\"(UC[A-Za-z0-9_-]{22})\"")

    /** Distinct channel ids in file order; empty when nothing usable is found. */
    fun channelIds(input: InputStream): List<String> {
        val bytes = input.readNBytes(MAX_BYTES)
        // A zip starts with "PK".
        if (bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            val ids = LinkedHashSet<String>()
            ZipInputStream(bytes.inputStream()).use { zip ->
                generateSequence { zip.nextEntry }.forEach { e ->
                    val n = e.name.lowercase()
                    if (!e.isDirectory && "subscription" in n && (n.endsWith(".csv") || n.endsWith(".json"))) {
                        ids += parseText(zip.readNBytes(MAX_BYTES).toString(Charsets.UTF_8))
                    }
                }
            }
            return ids.toList()
        }
        return parseText(bytes.toString(Charsets.UTF_8))
    }

    fun parseText(text: String): List<String> {
        val t = text.removePrefix("﻿")
        val ids = if (t.trimStart().let { it.startsWith("{") || it.startsWith("[") }) jsonId.findAll(t).map { it.groupValues[1] }
        else t.lineSequence().mapNotNull { csvId.find(it)?.groupValues?.get(1) } // header and malformed lines don't match
        return ids.distinct().toList()
    }
}
