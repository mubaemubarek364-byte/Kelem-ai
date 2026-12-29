package com.example.ui.components

import android.content.ClipboardManager
import android.content.Context

fun readSystemClipboardText(
    context: Context,
    composeClipboard: androidx.compose.ui.platform.ClipboardManager
): String? {
    val fromCompose = composeClipboard.getText()?.text
    if (!fromCompose.isNullOrBlank()) return fromCompose

    return try {
        val sysClipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = sysClipboard?.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        clip.getItemAt(0)?.coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }
}
