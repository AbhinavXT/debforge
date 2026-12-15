package com.abhinavxt.debforge.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast

/** Puts [text] on the clipboard; [confirmation] is toasted only where the system shows no confirmation of its own (before Android 13). */
fun copyText(context: Context, text: String, confirmation: String?) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(null, text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && confirmation != null) {
        Toast.makeText(context, confirmation, Toast.LENGTH_SHORT).show()
    }
}
