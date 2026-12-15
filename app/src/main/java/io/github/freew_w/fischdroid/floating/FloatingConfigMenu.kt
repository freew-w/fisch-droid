package io.github.freew_w.fischdroid.floating

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.navigationrail.NavigationRailView
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.freew_w.fischdroid.R
import io.github.freew_w.fischdroid.config.Config
import io.github.freew_w.fischdroid.config.PixelRegion
import io.github.freew_w.fischdroid.config.RodProfile
import io.github.freew_w.fischdroid.ui.toHexColor
import io.github.freew_w.fischdroid.ui.rodProfileLabel
import kotlin.math.hypot
import com.google.android.material.R as MaterialR

/**
 * Expanded floating configuration menu: a navigation rail plus one scrolling content pane per tab.
 *
 * Every control edits [Config] directly — the same store the pipeline snapshots per frame — so edits apply live. Region and color picking is delegated to the host,
 * which owns the frozen-frame overlays; the Show/Hide highlight toggles are display-only and stay
 * in memory.
 */
class FloatingConfigMenu(
    context: Context,
    private val onCollapse: () -> Unit,
    private val onResize: (dx: Float, dy: Float) -> Unit,
    private val onDrag: (dx: Float, dy: Float) -> Unit,
    private val onPickBlockedRegion: () -> Unit,
    private val onPickTrackRegion: () -> Unit,
    private val onToggleBlockedHighlight: (show: Boolean) -> Unit,
    private val onToggleTrackHighlight: (show: Boolean) -> Unit,
    private val onPickColor: () -> Unit,
    private val onRequestImeFocus: (View) -> Unit,
    private val onReleaseImeFocus: () -> Unit,
) {

    /** Display-only: whether each region's preview rectangle is on screen. */
    private var blockedHighlightShown = false
    private var trackHighlightShown = false

    val root: View = LayoutInflater.from(context).inflate(R.layout.view_floating_menu, null, false)

    private val card = root.findViewById<MaterialCardView>(R.id.floating_menu_card)
    private val rail = root.findViewById<NavigationRailView>(R.id.floating_nav_rail)

    private val blockedValue = root.findViewById<TextView>(R.id.floating_blocked_value)
    private val trackValue = root.findViewById<TextView>(R.id.floating_track_value)
    private val blockedPick = root.findViewById<View>(R.id.floating_blocked_pick)
    private val trackPick = root.findViewById<View>(R.id.floating_track_pick)
    private val blockedToggle = root.findViewById<MaterialButton>(R.id.floating_blocked_toggle)
    private val trackToggle = root.findViewById<MaterialButton>(R.id.floating_track_toggle)

    private val colorSwatch = root.findViewById<View>(R.id.floating_color_swatch)
    private val colorHex = root.findViewById<TextView>(R.id.floating_color_hex)
    private val colorPick = root.findViewById<View>(R.id.floating_color_pick)
    private val overlaySwitch = root.findViewById<MaterialSwitch>(R.id.floating_overlay_switch)

    private val profileDropdown =
        root.findViewById<MaterialAutoCompleteTextView>(R.id.floating_rod_profile)
    private val rodControlLayout = root.findViewById<TextInputLayout>(R.id.floating_rod_control_layout)
    private val rodControlInput = root.findViewById<TextInputEditText>(R.id.floating_rod_control)
    private val kpLayout = root.findViewById<TextInputLayout>(R.id.floating_kp_layout)
    private val kdLayout = root.findViewById<TextInputLayout>(R.id.floating_kd_layout)
    private val kpInput = root.findViewById<TextInputEditText>(R.id.floating_kp)
    private val kdInput = root.findViewById<TextInputEditText>(R.id.floating_kd)

    private val pickButtons = listOf(blockedPick, trackPick, colorPick)
    private val tabContent = listOf(
        R.id.floating_tab_main to R.id.floating_content_main,
        R.id.floating_tab_setup to R.id.floating_content_setup,
    )

    init {
        // Semi-transparent M3 surface: the game stays readable behind the menu.
        card.setCardBackgroundColor(
            ColorUtils.setAlphaComponent(
                context.themeColor(MaterialR.attr.colorSurfaceContainerHigh),
                (SURFACE_ALPHA * 255).toInt(),
            ),
        )

        root.findViewById<ResizeGripView>(R.id.floating_resize_grip)
            .onResize = { dx, dy -> onResize(dx, dy) }

        root.findViewById<View>(R.id.floating_collapse).setOnClickListener { onCollapse() }
        installHeaderDrag(context, root.findViewById(R.id.floating_menu_header))

        rail.setOnItemSelectedListener { item ->
            onReleaseImeFocus()
            showTab(item.itemId)
            true
        }
        rail.selectedItemId = R.id.floating_tab_main
        showTab(R.id.floating_tab_main)

        blockedPick.setOnClickListener {
            onReleaseImeFocus()
            onPickBlockedRegion()
        }
        trackPick.setOnClickListener {
            onReleaseImeFocus()
            onPickTrackRegion()
        }
        colorPick.setOnClickListener {
            onReleaseImeFocus()
            onPickColor()
        }
        blockedToggle.setOnClickListener {
            onReleaseImeFocus()
            val show = !blockedHighlightShown
            blockedHighlightShown = show
            refreshToggle(blockedToggle, show && !Config.blockedRegion.isEmpty)
            onToggleBlockedHighlight(show)
        }
        trackToggle.setOnClickListener {
            onReleaseImeFocus()
            val show = !trackHighlightShown
            trackHighlightShown = show
            refreshToggle(trackToggle, show && !Config.trackRegion.isEmpty)
            onToggleTrackHighlight(show)
        }

        overlaySwitch.isChecked = Config.showDetectionOverlay
        overlaySwitch.setOnCheckedChangeListener { _, checked ->
            onReleaseImeFocus()
            Config.showDetectionOverlay = checked
        }

        bindProfileDropdown(context, profileDropdown)
        syncRodControlVisibility()

        bindNumberField(
            rodControlInput,
            rodControlLayout,
            min = MIN_ROD_CONTROL,
            get = { Config.rodControl },
            set = { Config.rodControl = it },
        )
        bindNumberField(
            kpInput,
            kpLayout,
            min = 0f,
            get = { Config.positionGain },
            set = { Config.positionGain = it },
        )
        bindNumberField(
            kdInput,
            kdLayout,
            min = 0f,
            get = { Config.velocityGain },
            set = { Config.velocityGain = it },
        )

        renderRegions()
        renderColor()
    }

    /** Dragging the header moves the whole menu; taps elsewhere in the header do nothing. */
    private fun installHeaderDrag(context: Context, header: View) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var dragging = false

        header.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    onReleaseImeFocus()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && hypot(event.rawX - downRawX, event.rawY - downRawY) > touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        onDrag(event.rawX - lastRawX, event.rawY - lastRawY)
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    true
                }

                else -> false
            }
        }
    }

    private fun bindProfileDropdown(context: Context, dropdown: MaterialAutoCompleteTextView) {
        val labels = RodProfile.entries.map { context.getString(rodProfileLabel(it)) }
        dropdown.setAdapter(
            ArrayAdapter(context, android.R.layout.simple_list_item_1, labels),
        )
        dropdown.setText(context.getString(rodProfileLabel(Config.rodProfile)), false)
        dropdown.setOnItemClickListener { _, _, position, _ ->
            val profile = RodProfile.entries.getOrNull(position) ?: return@setOnItemClickListener
            Config.rodProfile = profile
            syncRodControlVisibility()
        }
    }

    /**
     * The dedicated detectors derive the bar from its fill and borders, so the generic bar-width
     * control is only meaningful (and only shown) for the generic rod profile.
     */
    private fun syncRodControlVisibility() {
        rodControlLayout.isVisible = Config.rodProfile == RodProfile.GENERIC
    }

    /**
     * Writes a valid value (>= [min]) to [Config] as it is typed, so the controller picks it up
     * live. Invalid text is flagged on the field and snaps back to the stored value on focus loss.
     */
    private fun bindNumberField(
        input: TextInputEditText,
        layout: TextInputLayout,
        min: Float,
        get: () -> Float,
        set: (Float) -> Unit,
    ) {
        input.setText(get().toString())
        // The menu window is non-focusable until a field is touched, so tapping one has to ask
        // for input focus explicitly before the field can take focus and raise the keyboard.
        input.setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) onRequestImeFocus(view)
            false
        }
        input.doAfterTextChanged { text ->
            val raw = text?.toString().orEmpty()
            val value = raw.trim().toFloatOrNull()
            when {
                value != null && value >= min -> {
                    layout.error = null
                    set(value)
                }

                raw.isNotEmpty() -> layout.error = root.context.getString(R.string.invalid_config_value)
                else -> layout.error = null
            }
        }
        input.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) return@setOnFocusChangeListener
            val value = input.text?.toString()?.trim()?.toFloatOrNull()
            if (value == null || value < min) {
                input.setText(get().toString())
                layout.error = null
            }
            // Releasing focus to a non-input (or to nothing) hands the window back to the game.
            input.post { if (root.findFocus() == null) onReleaseImeFocus() }
        }
    }

    /** Shows one tab pane, crossfading in the new one and hiding the others. */
    private fun showTab(itemId: Int) {
        val visibleId = tabContent.firstOrNull { it.first == itemId }?.second ?: return
        for ((_, contentId) in tabContent) {
            val content = root.findViewById<View>(contentId)
            if (contentId == visibleId) {
                content.visibility = View.VISIBLE
                content.alpha = 0f
                content.animate().alpha(1f).setDuration(TAB_FADE_MS).start()
            } else {
                content.animate().cancel()
                content.visibility = View.GONE
            }
        }
    }

    /** Re-renders both region rows from [Config]. */
    fun renderRegions() {
        renderRegion(
            region = Config.blockedRegion,
            valueView = blockedValue,
            toggle = blockedToggle,
            shown = blockedHighlightShown,
            formatRes = R.string.blocked_region_value,
        )
        renderRegion(
            region = Config.trackRegion,
            valueView = trackValue,
            toggle = trackToggle,
            shown = trackHighlightShown,
            formatRes = R.string.track_region_value,
        )
    }

    private fun renderRegion(
        region: PixelRegion,
        valueView: TextView,
        toggle: MaterialButton,
        shown: Boolean,
        formatRes: Int,
    ) {
        val picked = !region.isEmpty
        valueView.text = if (!picked) {
            root.context.getString(R.string.floating_region_unset)
        } else {
            root.context.getString(formatRes, region.x, region.y, region.width, region.height)
        }
        toggle.isEnabled = picked
        refreshToggle(toggle, shown && picked)
    }

    private fun refreshToggle(toggle: MaterialButton, shown: Boolean) {
        toggle.setText(if (shown) R.string.floating_hide else R.string.floating_show)
    }

    /** Whether a region's preview rectangle is currently shown; used by the host to resync. */
    fun isHighlightShown(blocked: Boolean): Boolean =
        if (blocked) blockedHighlightShown else trackHighlightShown

    /** Syncs one Show/Hide button with whether its region highlight is on screen. */
    fun setHighlightShown(blocked: Boolean, shown: Boolean) {
        if (blocked) {
            blockedHighlightShown = shown
            refreshToggle(blockedToggle, shown && !Config.blockedRegion.isEmpty)
        } else {
            trackHighlightShown = shown
            refreshToggle(trackToggle, shown && !Config.trackRegion.isEmpty)
        }
    }

    /** Re-renders the color row from [Config]. */
    fun renderColor() {
        val color = Config.fishColor
        colorSwatch.backgroundTintList = ColorStateList.valueOf(color)
        colorHex.text = color.toHexColor()
    }

    /** Pickers need a live capture session; without one the buttons are disabled. */
    fun setPickingEnabled(enabled: Boolean) {
        for (button in pickButtons) {
            button.isEnabled = enabled
            button.alpha = if (enabled) 1f else DISABLED_ALPHA
        }
    }

    private companion object {
        /** Defaults below this were tuned out of the generic controller; see Config.rodControl. */
        const val MIN_ROD_CONTROL = -0.3f
        const val SURFACE_ALPHA = 0.94f
        const val TAB_FADE_MS = 120L
        const val DISABLED_ALPHA = 0.5f
    }
}
