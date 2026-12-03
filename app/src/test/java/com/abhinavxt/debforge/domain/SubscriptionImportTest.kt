package com.abhinavxt.debforge.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SubscriptionImportTest {
    private val a = "UCaaaaaaaaaaaaaaaaaaaaaa"
    private val b = "UCbbbbbbbbbbbbbbbbbbbbbb"

    @Test fun quotedCommaTitle() {
        val csv = "Channel Id,Channel Url,Channel Title\n$a,http://www.youtube.com/channel/$a,\"Foo, Bar\"\n$b,http://www.youtube.com/channel/$b,Baz\n"
        assertEquals(listOf(a, b), SubscriptionImport.parseText(csv))
    }

    @Test fun headerOnly() = assertEquals(emptyList<String>(), SubscriptionImport.parseText("Channel Id,Channel Url,Channel Title\n"))

    @Test fun duplicatesAndMalformed() {
        val csv = "Channel Id,Channel Url,Channel Title\r\n$a,u,T\r\nnot a line\r\nUCshort,u,T\r\n$a,u,T again\r\n"
        assertEquals(listOf(a), SubscriptionImport.parseText(csv))
    }

    @Test fun json() = assertEquals(listOf(a), SubscriptionImport.parseText("[{\"snippet\":{\"resourceId\":{\"channelId\":\"$a\"}}}]"))

    @Test fun zip() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("Takeout/YouTube and YouTube Music/subscriptions/subscriptions.csv"))
            z.write("Channel Id,Channel Url,Channel Title\n$b,u,T\n".toByteArray())
            z.closeEntry()
        }
        assertEquals(listOf(b), SubscriptionImport.channelIds(out.toByteArray().inputStream()))
    }

    @Test fun localizedZipEntryNameAndLargeNeighbour() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("Takeout/YouTube/vídeos.json"))
            z.write(ByteArray(12 * 1024 * 1024) { ' '.code.toByte() }) // larger than the old whole-file cap; deflates to almost nothing
            z.closeEntry()
            z.putNextEntry(ZipEntry("Takeout/YouTube y YouTube Music/suscripciones/suscripciones.csv"))
            z.write("Channel Id,Channel Url,Channel Title\n$a,u,T\n".toByteArray())
            z.closeEntry()
        }
        assertEquals(listOf(a), SubscriptionImport.channelIds(out.toByteArray().inputStream()))
    }
}

class SubscriptionImportEntitiesTest {
    private val a = "UCaaaaaaaaaaaaaaaaaaaaaa"
    private val b = "UCbbbbbbbbbbbbbbbbbbbbbb"

    @Test fun titlesAndQuotedCommas() {
        val csv = "Channel ID,Channel URL,Channel title\n$a,u,\"Foo, \"\"Bar\"\"\"\n$b,u,\n$a,u,Dupe\n"
        assertEquals(listOf(ImportedChannel(a, "Foo, \"Bar\""), ImportedChannel(b, b)), SubscriptionImport.parseChannels(csv))
    }

    @Test fun entitiesAreCanonicalAndNothingOldIsNew() {
        val subs = com.abhinavxt.debforge.data.subscriptions.importEntities(listOf(ImportedChannel(a, "A"), ImportedChannel(a, "A2"), ImportedChannel(b, "B")), now = 5000)
        assertEquals(listOf("https://www.youtube.com/channel/$a", "https://www.youtube.com/channel/$b"), subs.map { it.url })
        assertEquals(listOf("A", "B"), subs.map { it.title })
        assertEquals(true, subs.all { it.since == 5000L && it.artworkUrl == null })
    }
}
