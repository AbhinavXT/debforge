package com.abhinavxt.debforge.domain.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedirectGuardTest {
    private val page = "https://movy.sx/watch/1"
    private fun blocks(
        target: String, enabled: Boolean = true, redirect: Boolean = false,
        clicked: String? = null, age: Long = 100, gesture: Boolean = false, actionable: Boolean = false
    ) = RedirectGuard.blocks(enabled, target, page, redirect, clicked, age, gesture, actionable)

    @Test fun sameSiteAllowed() = assertFalse(blocks("https://cdn.movy.sx/x"))
    @Test fun clickedLinkAllowed() = assertFalse(blocks("https://other.com/a", clicked = "https://www.other.com/a"))
    @Test fun staleClickBlocked() = assertTrue(blocks("https://other.com/a", clicked = "https://other.com/a", age = 5000))
    @Test fun clickOnDifferentLinkBlocked() = assertTrue(blocks("https://s8ey.com/x", clicked = "https://other.com/a"))
    @Test fun scriptRedirectBlocked() = assertTrue(blocks("https://s8ey.com/x"))
    @Test fun serverRedirectAllowed() = assertFalse(blocks("https://s8ey.com/x", redirect = true))
    @Test fun adBlockOffAllowed() = assertFalse(blocks("https://s8ey.com/x", enabled = false))

    @Test fun gestureAfterLinkTapAllowed() = assertFalse(blocks("https://other.com/a", clicked = "https://movy.sx/#", gesture = true, actionable = true))
    @Test fun gestureAfterButtonTapAllowed() = assertFalse(blocks("https://other.com/a", clicked = "", gesture = true, actionable = true))
    @Test fun gestureAfterBareTapBlocked() = assertTrue(blocks("https://other.com/a", gesture = true, actionable = false))
    @Test fun gestureAfterStaleTapBlocked() = assertTrue(blocks("https://other.com/a", clicked = "", age = 5000, gesture = true, actionable = true))
    @Test fun actionableTapWithoutGestureBlocked() = assertTrue(blocks("https://other.com/a", clicked = "", gesture = false, actionable = true))
    @Test fun hijackedLinkTapBlocked() = assertTrue(blocks("https://ads.example/x", clicked = "https://other.com/a", gesture = true, actionable = true))
    @Test fun javascriptLinkTapAllowed() = assertFalse(blocks("https://other.com/a", clicked = "javascript:go()", gesture = true, actionable = true))
    @Test fun bareTapAfterButtonTapBlocked() = assertTrue(blocks("https://ads.example/x", clicked = "", gesture = true, actionable = false))
    @Test fun noGestureBlocked() = assertTrue(blocks("https://other.com/a"))
    @Test fun sameSiteLinkRedirectorHopAllowed() = assertFalse(blocks("https://other.com/a", clicked = "https://movy.sx/out?u=1"))
    @Test fun staleSameSiteLinkBlocked() = assertTrue(blocks("https://other.com/a", clicked = "https://movy.sx/out?u=1", age = 5000))

    @Test fun popupWithoutLinkTapBlocked() = assertFalse(RedirectGuard.allowsPopup(true, "https://ul.ads.cyou/x", null, 0))
    @Test fun popupForOtherLinkBlocked() = assertFalse(RedirectGuard.allowsPopup(true, "https://ul.ads.cyou/x", "https://other.com/a", 100))
    @Test fun popupForTappedBlankLinkAllowed() = assertTrue(RedirectGuard.allowsPopup(true, "https://other.com/a", "https://www.other.com/a", 100))
    @Test fun popupBlockerOffAllowed() = assertTrue(RedirectGuard.allowsPopup(false, "https://ul.ads.cyou/x", null, 0))
}
