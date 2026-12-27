package com.abhinavxt.debforge.data.watchlist

import android.content.Context
import android.content.Intent
import com.abhinavxt.debforge.MainActivity

/** How things outside the app's screens (notifications) open the Watchlist. */
object WatchlistLinks {
    const val EXTRA_OPEN_WATCHLIST = "com.abhinavxt.debforge.extra.OPEN_WATCHLIST"

    fun openIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(EXTRA_OPEN_WATCHLIST, true)
}
