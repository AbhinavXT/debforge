package com.abhinavxt.debforge.player.car

import com.abhinavxt.debforge.player.car.CarAccess.hexBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CarLogicTest {
    private fun allowed(own: Boolean = false, pkg: String = "x", trusted: Boolean = false, pkgUid: Int? = 10, uid: Int = 10, car: Boolean = false) =
        CarAccess.browseAllowed(own, pkg, trusted, pkgUid, uid) { car }

    @Test fun ownTrustedAndVerifiedCarsMayBrowse() {
        assertTrue(allowed(own = true))
        assertTrue(allowed(trusted = true))
        assertTrue(allowed(trusted = true, pkgUid = null)) // a system app we cannot see
        assertTrue(allowed(car = true))
    }

    @Test fun othersMayNot() {
        assertFalse(allowed())
        assertFalse(allowed(pkg = "com.android.systemui", trusted = true))
        assertFalse(allowed(trusted = true, uid = 11)) // claims another app's package name
        assertFalse(allowed(car = true, uid = 11))
        assertFalse(allowed(car = true, pkgUid = null))
    }

    @Test fun pages() {
        val items = (1..5).toList()
        assertEquals(listOf(1, 2), pageOf(items, 0, 2))
        assertEquals(listOf(5), pageOf(items, 2, 2))
        assertEquals(emptyList<Int>(), pageOf(items, 3, 2))
        assertEquals(items, pageOf(items, 0, Int.MAX_VALUE))
        assertEquals(emptyList<Int>(), pageOf(items, Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(emptyList<Int>(), pageOf(items, -1, 2))
        assertEquals(emptyList<Int>(), pageOf(items, 0, 0))
    }

    @Test fun playIdsRoundTrip() {
        val parent = "group:ALBUMS:a/b c\u0000artist%"
        assertEquals(parent to "yt:a/b:1", parsePlayId(playId(parent, "yt:a/b:1")))
        listOf("", "root", "play/", "play/a", "play/a/b/c").forEach { assertNull(parsePlayId(it)) }
    }

    @Test fun hex() = assertEquals(listOf<Byte>(-3, 0, 12), "fd000c".hexBytes().toList())
}
