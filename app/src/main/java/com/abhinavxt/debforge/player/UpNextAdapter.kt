package com.abhinavxt.debforge.player

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import coil.load

/** The rows of the player's "Up next" dialog: a small picture (when the item has one) and the title. */
internal class UpNextAdapter(private val context: Context, private val items: List<QueuedEpisode>) : BaseAdapter() {
    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun getItemId(position: Int) = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val dp = context.resources.displayMetrics.density
        val row = convertView as? LinearLayout ?: LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            val pad = (12 * dp).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
            addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }, LinearLayout.LayoutParams((96 * dp).toInt(), (54 * dp).toInt()))
            val title = android.util.TypedValue()
            addView(
                TextView(context).apply {
                    // The dialog's own text colour, light or dark.
                    if (context.theme.resolveAttribute(android.R.attr.textAppearanceListItemSmall, title, true)) setTextAppearance(title.resourceId)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = pad }
            )
        }
        val item = items[position]
        (row.getChildAt(0) as ImageView).load(item.artworkUrl)
        (row.getChildAt(1) as TextView).text = item.title
        return row
    }
}
