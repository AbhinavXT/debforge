package com.abhinavxt.debforge.domain

import java.io.InputStream
import java.util.zip.ZipInputStream

/** A channel of a subscriptions export; [title] falls back to the id when the file has none. */
data class ImportedChannel(val id: String, val title: String)

/** Reads channels from a Google Takeout YouTube subscriptions export: subscriptions.csv, its JSON form, or a zip holding either. */
object SubscriptionImport {
    private const val MAX_BYTES = 8 * 1024 * 1024
    private val csvRow = Regex("^\\s*\"?(UC[A-Za-z0-9_-]{22})\"?\\s*,[^,]*,(.*)$")
    private val jsonId = Regex("\"channelId\"\\s*:\\s*\"(UC[A-Za-z0-9_-]{22})\"")

    /** Distinct channels in file order; empty when nothing usable is found. Zips are streamed, so a large Takeout is fine. */
    fun channels(input: InputStream): List<ImportedChannel> {
        val buffered = input.buffered()
        buffered.mark(4)
        val head = buffered.readNBytes(2)
        buffered.reset()
        // A zip starts with "PK".
        if (head.size == 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
            val ids = ArrayList<ImportedChannel>()
            ZipInputStream(buffered).use { zip ->
                generateSequence { zip.nextEntry }.forEach { e ->
                    val n = e.name.lowercase()
                    // Takeout localizes file names, so every csv/json entry is tried; the id patterns ignore other files.
                    if (!e.isDirectory && (n.endsWith(".csv") || n.endsWith(".json"))) {
                        ids += parseChannels(zip.readNBytes(MAX_BYTES).toString(Charsets.UTF_8))
                    }
                }
            }
            return ids.distinctBy { it.id }
        }
        return parseChannels(buffered.readNBytes(MAX_BYTES).toString(Charsets.UTF_8))
    }

    fun channelIds(input: InputStream): List<String> = channels(input).map { it.id }

    fun parseText(text: String): List<String> = parseChannels(text).map { it.id }

    fun parseChannels(text: String): List<ImportedChannel> {
        val t = text.removePrefix("\uFEFF")
        val rows = if (t.trimStart().let { it.startsWith("{") || it.startsWith("[") }) jsonId.findAll(t).map { ImportedChannel(it.groupValues[1], it.groupValues[1]) }
        else t.lineSequence().mapNotNull { line -> // header and malformed lines don't match
            csvRow.find(line)?.let { m -> ImportedChannel(m.groupValues[1], m.groupValues[2].trim().removeSurrounding("\"").replace("\"\"", "\"").ifBlank { m.groupValues[1] }) }
        }
        return rows.distinctBy { it.id }.toList()
    }
}
