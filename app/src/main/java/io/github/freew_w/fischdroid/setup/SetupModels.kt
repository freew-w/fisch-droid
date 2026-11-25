package io.github.freew_w.fischdroid.setup

import io.github.freew_w.fischdroid.config.PixelRegion
import java.io.Serializable

/** The kinds of value the setup widget can pick from an image. */
enum class SetupFieldType {
    /** Two pixels: top-left, then bottom-right. Stored as x, y, width, height. */
    REGION,

    /** The RGB color of a single pixel. */
    COLOR,
}

/** A single screen point inside the picked image. */
data class PixelPoint(val x: Int, val y: Int) : Serializable {
    fun toIntArray() = intArrayOf(x, y)
}

/**
 * One value the setup widget can collect. Serializable because it is passed between the wizard,
 * the main screen and [SetupActivity] through an Intent.
 */
data class SetupField(
    val id: String,
    val label: String,
    val type: SetupFieldType,
    val initialRegion: PixelRegion? = null,
    val initialColor: Int? = null,
) : Serializable {
    companion object {
        fun region(id: String, label: String, initial: PixelRegion? = null) =
            SetupField(
                id = id,
                label = label,
                type = SetupFieldType.REGION,
                initialRegion = initial,
            )

        fun color(id: String, label: String, initial: Int? = null) =
            SetupField(
                id = id,
                label = label,
                type = SetupFieldType.COLOR,
                initialColor = initial,
            )
    }
}

/** Formats an ARGB color as #RRGGBB for display. */
fun Int.toHexColor(): String = String.format(java.util.Locale.US, "#%06X", this and 0xFFFFFF)
