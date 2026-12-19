package com.abhinavxt.debforge.ui.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TabListTest {
    private fun three(): TabList = TabList.single("a").open(false, "b")!!.open(false, "c")!!

    @Test fun openMakesTheNewTabCurrent() {
        val l = three()
        assertEquals(listOf("a", "b", "c"), l.tabs.map { it.url })
        assertEquals("c", l.current.url)
    }

    @Test fun capRefusesTheEleventhTab() {
        var l = TabList.single()
        repeat(MAX_TABS - 1) { l = l.open(false)!! }
        assertEquals(MAX_TABS, l.tabs.size)
        assertNull(l.open(true))
    }

    @Test fun selectSwitchesAndIgnoresUnknownIds() {
        val l = three()
        val a = l.tabs[0].id
        assertEquals(a, l.select(a).currentId)
        assertSame(l, l.select(999))
    }

    @Test fun closingTheCurrentTabSelectsItsNeighbour() {
        val l = three()
        // c is last: previous becomes current
        assertEquals("b", l.close(l.currentId).current.url)
        // b in the middle: the next one
        val mid = l.select(l.tabs[1].id)
        assertEquals("c", mid.close(mid.currentId).current.url)
        // first: the next one
        val first = l.select(l.tabs[0].id)
        assertEquals("b", first.close(first.currentId).current.url)
    }

    @Test fun closingAnotherTabKeepsTheCurrentOne() {
        val l = three()
        val closed = l.close(l.tabs[0].id)
        assertEquals(2, closed.tabs.size)
        assertEquals(l.currentId, closed.currentId)
    }

    @Test fun closingTheLastTabLeavesOneHomeTab() {
        val l = TabList.single("a")
        val c = l.close(l.currentId)
        assertEquals(1, c.tabs.size)
        assertEquals(BROWSER_HOME, c.current.url)
        assertTrue(c.currentId != l.currentId)
    }

    @Test fun privateProfileIsWipedOnlyWhenTheLastPrivateTabCloses() {
        val l = TabList.single("a").open(true, "p1")!!.open(true, "p2")!!
        val (p1, p2) = l.tabs.filter { it.private }
        val one = l.close(p1.id)
        assertFalse(TabList.lastPrivateClosed(l, one))
        assertTrue(TabList.lastPrivateClosed(one, one.close(p2.id)))
        assertFalse(TabList.lastPrivateClosed(l, l.close(l.tabs[0].id)))
        assertFalse(TabList.lastPrivateClosed(TabList.single(), TabList.single().open(false)!!))
    }

    @Test fun mergeKeepsEarlyTabsAndTheirCurrentOne() {
        val saved = TabList.decode("a\nb", 0)
        val early = TabList.single("home").open(true, "p")!!
        val extras = early.tabs.drop(1)
        val m = TabList.merge(saved, extras, early.currentId)
        assertEquals(listOf("a", "b", "p"), m.tabs.map { it.url })
        assertEquals("p", m.current.url)
        assertTrue(m.current.private)
        assertEquals(m.tabs.size, m.tabs.map { it.id }.toSet().size)
        // no early current: the saved one stays
        assertEquals("a", TabList.merge(saved, extras, null).current.url)
        assertSame(saved, TabList.merge(saved, emptyList(), null))
    }

    @Test fun mergeOverTheCapDropsTheOldestSavedTabs() {
        val saved = TabList.decode((1..MAX_TABS).joinToString("\n") { "s$it" }, MAX_TABS - 1)
        val extras = TabList.single("x").open(false, "y")!!.tabs.drop(1) + TabList.single("z").tabs
        val m = TabList.merge(saved, extras, null)
        assertEquals(MAX_TABS, m.tabs.size)
        assertEquals(listOf("y", "z"), m.tabs.takeLast(2).map { it.url })
        assertEquals("s3", m.tabs.first().url)
        assertEquals("s10", m.current.url)
    }

    @Test fun idsAreNotReused() {
        val l = three().close(three().tabs[2].id)
        val ids = l.open(false)!!.tabs.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun encodeSkipsPrivateTabsAndKeepsTheCurrentIndex() {
        val l = TabList.single("a").open(true, "secret")!!.open(false, "b")!!
        assertEquals("a\nb" to 1, l.encode())
        // current is private: falls back to the first
        val p = l.select(l.tabs[1].id)
        assertEquals("a\nb" to 0, p.encode())
        // private after the second normal tab: that one
        val q = l.open(true, "s2")!!
        assertEquals("a\nb" to 1, q.encode())
    }

    @Test fun decodeRoundTripsAndFollowsUrlChanges() {
        val l = three()
        l.current.url = "c2"
        val (urls, i) = l.encode()
        val back = TabList.decode(urls, i)
        assertEquals(listOf("a", "b", "c2"), back.tabs.map { it.url })
        assertEquals("c2", back.current.url)
        assertFalse(back.tabs.any { it.private })
        // new ids keep counting past the restored ones
        assertEquals(4, back.open(false)!!.tabs.map { it.id }.toSet().size)
    }

    @Test fun decodeIsForgivingAboutBadData() {
        assertEquals(listOf(BROWSER_HOME), TabList.decode("", 0).tabs.map { it.url })
        assertEquals(listOf(BROWSER_HOME), TabList.decode("\n \n", 3).tabs.map { it.url })
        assertEquals("b", TabList.decode("a\nb", 99).current.url)
        assertEquals("a", TabList.decode("a\nb", -1).current.url)
        assertEquals(MAX_TABS, TabList.decode((1..30).joinToString("\n") { "u$it" }, 0).tabs.size)
    }
}
