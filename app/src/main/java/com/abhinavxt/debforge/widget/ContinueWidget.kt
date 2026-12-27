package com.abhinavxt.debforge.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Home-screen widget: posters of what's not finished; a tap carries on where it stopped.
 * [ContinueWidgetSync] keeps it current while the app process is alive.
 */
@AndroidEntryPoint
class ContinueWidget : AppWidgetProvider() {

    @Inject lateinit var sync: ContinueWidgetSync

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        refresh()
    }

    /** Resized: the number of posters follows the width. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        refresh()
    }

    /** Keeps the process alive until the redraw is done (goAsync allows ~10 s). */
    private fun refresh() {
        val pending = goAsync()
        scope.launch {
            try {
                sync.refresh()
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
