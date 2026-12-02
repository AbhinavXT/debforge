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
}
