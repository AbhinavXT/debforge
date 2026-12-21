package com.abhinavxt.debforge.domain.adblock

/**
 * Decides whether a page that sends the browser to another site did so for the user.
 * Ad scripts change the location (or open a window) on a tap that was not on a link;
 * a real link tap is remembered by the page script as [clickedHref]; [hasGesture] is the browser's own user-gesture flag.
 */
object RedirectGuard {
    /** How long after a link tap its navigation still counts as that tap's. */
    const val CLICK_WINDOW_MS = 1500L

    /** True to stop the navigation to [target] from the page at [current]. Address-bar, history and back loads never reach this. */
    fun blocks(
        enabled: Boolean,
        target: String,
        current: String,
        isServerRedirect: Boolean,
        clickedHref: String?,
        clickAgeMs: Long,
        hasGesture: Boolean = false
    ): Boolean {
        if (!enabled || isServerRedirect) return false
        val to = Hosts.of(target)
        val from = Hosts.of(current)
        if (to.isEmpty() || from.isEmpty() || Hosts.site(to) == Hosts.site(from)) return false
        // The browser saw a real tap or key behind this navigation (a button, a script on a link, a redirector page).
        if (hasGesture) return false
        if (clickedHref == null || clickAgeMs !in 0..CLICK_WINDOW_MS) return true
        val tapped = Hosts.site(Hosts.of(clickedHref))
        // The tapped link is the target, or it was a link on this very site (an out-link redirector hop such as t.co or /url?q=).
        return tapped != Hosts.site(to) && tapped != Hosts.site(from)
    }

    /** A pop-up is only for a link the user tapped: a gesture alone is not enough, ad scripts open windows on any tap. */
    fun allowsPopup(enabled: Boolean, target: String, clickedHref: String?, clickAgeMs: Long): Boolean =
        !enabled || (clickedHref != null && clickAgeMs in 0..CLICK_WINDOW_MS &&
            Hosts.site(Hosts.of(clickedHref)) == Hosts.site(Hosts.of(target)))
}
