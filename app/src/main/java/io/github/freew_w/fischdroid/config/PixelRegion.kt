package io.github.freew_w.fischdroid.config

/**
 * An inclusive pixel rectangle picked from a screen capture, such as the track the fish bar moves
 * across or the blocked region.
 *
 * [isEmpty] is the "nothing picked yet" state: a fresh install has no region until the user picks
 * one, and [contains] is false everywhere for an empty region.
 */
data class PixelRegion(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
) {
    val isEmpty: Boolean
        get() = width <= 0 || height <= 0

    fun contains(px: Int, py: Int): Boolean =
        px in x until x + width && py in y until y + height
}
