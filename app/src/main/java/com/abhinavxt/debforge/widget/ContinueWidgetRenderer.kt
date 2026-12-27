package com.abhinavxt.debforge.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.widget.RemoteViews
import com.abhinavxt.debforge.AppActions
import com.abhinavxt.debforge.R

/** Builds the Continue watching widget's RemoteViews. */
object ContinueWidgetRenderer {

    fun widgetIds(context: Context): IntArray =
        AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, ContinueWidget::class.java))

    /** Updates every placed widget, each with as many posters as its width holds. */
    fun push(context: Context, state: ContinueState, art: Map<String, Bitmap>) {
        val manager = AppWidgetManager.getInstance(context)
        widgetIds(context).forEach { id ->
            val width = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            manager.updateAppWidget(id, render(context, state, art, continueSlots(width)))
        }
    }

    fun render(context: Context, state: ContinueState, art: Map<String, Bitmap>, slots: Int): RemoteViews {
        val tiles = if (state.locked) emptyList() else state.tiles
        val v = RemoteViews(context.packageName, R.layout.widget_continue)
        v.setViewVisibility(R.id.widget_empty, if (tiles.isEmpty()) View.VISIBLE else View.GONE)
        v.setTextViewText(
            R.id.widget_empty,
            context.getString(if (state.locked) R.string.widget_continue_locked else R.string.widget_continue_empty)
        )
        v.setViewVisibility(R.id.widget_tiles, if (tiles.isEmpty()) View.GONE else View.VISIBLE)
        v.removeAllViews(R.id.widget_tiles)
        for (slot in 0 until if (tiles.isEmpty()) 0 else slots) {
            val item = RemoteViews(context.packageName, R.layout.widget_continue_item)
            val tile = tiles.getOrNull(slot)
            if (tile == null) {
                // Keeps the posters there are at their usual width.
                item.setViewVisibility(R.id.widget_item, View.INVISIBLE)
            } else {
                val bitmap = art[tile.itemId]
                if (bitmap != null) item.setImageViewBitmap(R.id.widget_item_art, bitmap)
                item.setViewVisibility(R.id.widget_item_art, if (bitmap != null) View.VISIBLE else View.GONE)
                item.setViewVisibility(R.id.widget_item_tile, if (bitmap != null) View.GONE else View.VISIBLE)
                item.setTextViewText(R.id.widget_item_tile, tile.title)
                item.setTextViewText(R.id.widget_item_title, tile.title)
                item.setProgressBar(R.id.widget_item_progress, 100, tile.percent, false)
                item.setContentDescription(R.id.widget_item, tile.title)
                item.setOnClickPendingIntent(R.id.widget_item, AppActions.playSaved(context, tile.itemId, slot))
            }
            v.addView(R.id.widget_tiles, item)
        }
        v.setOnClickPendingIntent(R.id.widget_root, AppActions.pending(context, null))
        return v
    }
}
