package com.pixeltune.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast

/** Copies [text] for pasting into a message. Android 13 and newer confirm it on screen themselves. */
fun copyDetails(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("aTuneup details", text))
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Details copied", Toast.LENGTH_SHORT).show()
}
