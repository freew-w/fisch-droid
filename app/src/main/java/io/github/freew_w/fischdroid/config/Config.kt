package io.github.freew_w.fischdroid.config

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import androidx.core.content.edit
import io.github.freew_w.fischdroid.control.ControlTuning
import io.github.freew_w.fischdroid.detection.TrackGeometry

/**
 * The picked rectangles stored in [Config]. Add an entry here for a new region, then a matching
 * property and [Config.region]/[Config.setRegion] branch below, and a row in the setup tab.
 */
enum class ConfigRegion {
    BLOCKED,
    TRACK,
}

/**
 * Persisted, live-editable configuration. Two shapes of tunable exist here:
 *
 * - a scalar is a `var` property over one preference key, exposed once more by [snapshot];
 * - a picked rectangle is also a `var`, but its getter reads four sibling keys through [readRegion]
 *   and its setter writes them through [writeRegion], so one assignment replaces a whole region and
 *   no reader can see half of it. Adding one costs a prefix constant and one property such as
 *   [trackRegion].
 */
object Config {
    private const val PREFS_NAME = "config"
    private const val REGION_TRACK = "track"
    private const val REGION_BLOCKED = "blocked"
    private const val KEY_ROD_CONTROL = "rod_control"
    private const val KEY_POSITION_GAIN = "position_gain"
    private const val KEY_VELOCITY_GAIN = "velocity_gain"
    private const val KEY_FISH_COLOR = "fish_color"
    private const val KEY_ROD_PROFILE = "rod_profile"
    private const val KEY_SHOW_DETECTION_OVERLAY = "show_detection_overlay"

    private var preferences: SharedPreferences? = null

    fun init(context: Context) {
        if (preferences != null) return
        preferences =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val prefs: SharedPreferences
        get() = preferences
            ?: error("Config.init(context) must be called before reading or writing configuration")

    /** Generic-detector bar width; only meaningful for [RodProfile.GENERIC]. */
    var rodControl: Float
        get() = prefs.getFloat(KEY_ROD_CONTROL, 0f)
        set(value) = prefs.edit { putFloat(KEY_ROD_CONTROL, value) }

    var positionGain: Float
        get() = prefs.getFloat(KEY_POSITION_GAIN, 1f)
        set(value) = prefs.edit { putFloat(KEY_POSITION_GAIN, value) }

    var velocityGain: Float
        get() = prefs.getFloat(KEY_VELOCITY_GAIN, 0.5f)
        set(value) = prefs.edit { putFloat(KEY_VELOCITY_GAIN, value) }

    /**
     * Reads the region stored under `<prefix>_x`, `_y`, `_w` and `_h`. An unpicked region reads as
     * the all-zero [PixelRegion], whose [PixelRegion.isEmpty] is the "not picked yet" state.
     */
    private fun readRegion(prefix: String): PixelRegion = PixelRegion(
        x = prefs.getInt(prefix + "_x", 0),
        y = prefs.getInt(prefix + "_y", 0),
        width = prefs.getInt(prefix + "_w", 0),
        height = prefs.getInt(prefix + "_h", 0),
    )

    /** Stores all four keys of a region in one editor commit, so no reader sees half of it. */
    private fun writeRegion(prefix: String, region: PixelRegion) {
        prefs.edit {
            putInt(prefix + "_x", region.x)
            putInt(prefix + "_y", region.y)
            putInt(prefix + "_w", region.width)
            putInt(prefix + "_h", region.height)
        }
    }

    /** The track the fish bar moves across, as picked in the floating setup tab. */
    var trackRegion: PixelRegion
        get() = readRegion(REGION_TRACK)
        set(value) = writeRegion(REGION_TRACK, value)

    /** The blocked region (the open-inventory control) as picked in the floating setup tab. */
    var blockedRegion: PixelRegion
        get() = readRegion(REGION_BLOCKED)
        set(value) = writeRegion(REGION_BLOCKED, value)

    /** The picked rectangle for [region]; an unpicked region reads as empty. */
    fun region(region: ConfigRegion): PixelRegion = when (region) {
        ConfigRegion.BLOCKED -> blockedRegion
        ConfigRegion.TRACK -> trackRegion
    }

    /** Replaces the picked rectangle for [region]. */
    fun setRegion(region: ConfigRegion, value: PixelRegion) {
        when (region) {
            ConfigRegion.BLOCKED -> blockedRegion = value
            ConfigRegion.TRACK -> trackRegion = value
        }
    }

    var fishColor: Int
        get() = prefs.getInt(KEY_FISH_COLOR, Color.rgb(67, 75, 91))
        set(value) = prefs.edit { putInt(KEY_FISH_COLOR, value) }

    /** Unknown or missing stored names fall back to [RodProfile.GENERIC]. */
    var rodProfile: RodProfile
        get() = prefs.getString(KEY_ROD_PROFILE, null)
            ?.let { name -> RodProfile.entries.firstOrNull { it.name == name } }
            ?: RodProfile.GENERIC
        set(value) = prefs.edit { putString(KEY_ROD_PROFILE, value.name) }

    /**
     * Whether the accessibility HUD draws detections. Read by the overlay owner, not by the
     * pipeline: it is a presentation switch, so it deliberately stays out of [Settings].
     */
    var showDetectionOverlay: Boolean
        get() = prefs.getBoolean(KEY_SHOW_DETECTION_OVERLAY, true)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_DETECTION_OVERLAY, value) }

    /**
     * Listens for preference writes. The overlay owner uses this to apply [showDetectionOverlay]
     * live; keep a strong reference to [listener], `SharedPreferences` only stores it weakly.
     */
    fun addPreferenceListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun removePreferenceListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    /**
     * Reads the whole automation configuration at once. The pipeline calls this once per frame so
     * edits from the setup screens are picked up live, and so tests can build a [Settings] without
     * touching `SharedPreferences`. A new tunable needs a property above and a field here.
     */
    fun snapshot(): Settings {
        val track = trackRegion
        return Settings(
            track = TrackGeometry(track.x, track.y, track.width, track.height, rodControl),
            control = ControlTuning(positionGain, velocityGain),
            blockedRegion = blockedRegion,
            fishColor = fishColor,
            rodProfile = rodProfile,
        )
    }
}
