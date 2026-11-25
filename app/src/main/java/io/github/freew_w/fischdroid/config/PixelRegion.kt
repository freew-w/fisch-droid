package io.github.freew_w.fischdroid.config

import java.io.Serializable
import kotlin.math.abs
import kotlin.math.min

/**
 * An inclusive pixel rectangle picked from a screen capture, such as the track the fish bar moves
 * across or the blocked region.
 *
 * [isEmpty] is the "nothing picked yet" state: a fresh install has no region until the user picks
 * one, and [contains] is false everywhere for an empty region. Serializable because the setup
 * wizard passes the picked region back through an Intent.
 */
data class PixelRegion(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
) : Serializable {
    val isEmpty: Boolean
        get() = width <= 0 || height <= 0

    fun contains(px: Int, py: Int): Boolean =
        px in x until x + width && py in y until y + height

    fun toIntArray() = intArrayOf(x, y, width, height)

    companion object {
        /**
         * Builds an inclusive region from two corners. Two adjacent corners still describe a 1x1
         * region, so width and height are the distance plus one.
         */
        fun fromCorners(startX: Int, startY: Int, endX: Int, endY: Int) = PixelRegion(
            x = min(startX, endX),
            y = min(startY, endY),
            width = abs(startX - endX) + 1,
            height = abs(startY - endY) + 1,
        )
    }
}
