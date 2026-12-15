package io.github.freew_w.fischdroid.floating

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import androidx.core.content.ContextCompat

/** Resolves a theme attribute such as `colorPrimary` to an ARGB color. */
fun Context.themeColor(attr: Int, fallback: Int = Color.MAGENTA): Int {
    val value = TypedValue()
    if (!theme.resolveAttribute(attr, value, true)) return fallback
    return if (value.resourceId != 0) {
        ContextCompat.getColor(this, value.resourceId)
    } else {
        value.data
    }
}
