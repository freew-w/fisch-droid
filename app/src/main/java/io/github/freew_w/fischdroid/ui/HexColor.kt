package io.github.freew_w.fischdroid.ui

import java.util.Locale

/** Formats an ARGB color as #RRGGBB for display. */
fun Int.toHexColor(): String = String.format(Locale.US, "#%06X", this and 0xFFFFFF)
