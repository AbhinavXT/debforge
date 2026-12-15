package com.abhinavxt.debforge.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast

/** Puts [text] on the clipboard; [confirmation] is toasted only where the system shows no confirmation of its own (before Android 13). */
fun copyText(context: Context, text: String, confirmation: String?) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(null, text)
    // The link is bound to the account: keep it out of the clipboard preview and history.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = android.os.PersistableBundle().apply {
            putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && confirmation != null) {
        Toast.makeText(context, confirmation, Toast.LENGTH_SHORT).show()
    }
}
