package io.github.freew_w.fischdroid.floating

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import io.github.freew_w.fischdroid.R
import io.github.freew_w.fischdroid.config.Config
import io.github.freew_w.fischdroid.config.ConfigRegion
import io.github.freew_w.fischdroid.config.PixelRegion

/**
 * Hosts the floating configuration menu in the accessibility service.
 *
 * Owns every window (button, menu, pickers) plus their positions and sizes, and drives the
 * circle ↔ menu ↔ picker transitions. The menu edits [Config]; a picked region or color is written
 * there on confirm, and the pipeline picks it up on its next per-frame snapshot.
 *
 * Windows:
 * - button: small, tap expands the menu, drag moves it.
 * - menu: focusable so the Kp/Kd fields can receive the IME; touches outside still pass through.
 * - pickers: full-screen, not focusable, dismissed on their own confirm/cancel buttons.
 */
class FloatingConfigHost(
    private val service: AccessibilityService,
    private val isCaptureActive: () -> Boolean,
    private val onStopCapture: () -> Unit,
) {

    private val themedContext: Context =
        ContextThemeWrapper(service, R.style.Theme_FischDroid)
    private val windowManager: WindowManager =
        service.getSystemService(WindowManager::class.java)
    private val screen = FloatingScreen(service)

    private val shadowPad = service.resources.getDimensionPixelSize(R.dimen.floating_shadow_pad)
    private val buttonWindowSize =
        service.resources.getDimensionPixelSize(R.dimen.floating_button_size) + 2 * shadowPad
    private val edgeMargin = service.resources.getDimensionPixelSize(R.dimen.space_xl)

    private val menuSizing = MenuSizing(service, themedContext)

    private val button = FloatingConfigButton(
        context = themedContext,
        onClick = ::expand,
        onDrag = ::moveButton,
    )

    private var menu: FloatingConfigMenu? = null
    private var menuWidth = 0
    private var menuHeight = 0

    /** Window-space position of the floating button; survives collapse/expand. */
    private var buttonX = -1
    private var buttonY = -1

    private var menuX = 0
    private var menuY = 0

    /** Sub-pixel remainder of an in-flight grip drag or header drag. */
    private var resizeCarryX = 0f
    private var resizeCarryY = 0f
    private var moveCarryX = 0f
    private var moveCarryY = 0f

    private var attached = false
    private var captureActive = false
    private var expanded = false
    private var buttonAttached = false
    private var menuAttached = false

    private val imeFocus =
        MenuImeFocus(service, windowManager, { menu?.root }, { menuAttached })

    private val pickerFrames = PickerFrameCapture(
        isReady = { attached && captureActive },
        isMenuShown = { expanded && menuAttached },
        showMarker = { menu?.showPickerMarker() },
        isImeFocused = { imeFocus.focusable },
        releaseIme = imeFocus::release,
        hideMenu = ::hideMenuForPicker,
        restoreMenu = ::closePickers,
        refreshScreen = ::refreshScreen,
        screenshot = { callback -> captureScreen(service, callback) },
        onNoCapture = { toast(R.string.floating_pick_needs_capture) },
    )

    private var regionPicker: RegionPickerOverlay? = null
    private var pointPicker: PointPickerOverlay? = null

    private val highlights: Map<ConfigRegion, RegionHighlight> =
        ConfigRegion.entries.associateWith { RegionHighlight(themedContext, windowManager) }

    /**
     * Refreshes the cached display bounds after a display rotation or resize. A portrait phone
     * turned into a landscape game used to keep the portrait bounds, which clamped the menu and
     * button at the portrait edge and sized the pickers to only part of the screen.
     */
    fun onConfigurationChanged() {
        refreshScreen()
    }

    private fun refreshScreen() {
        val displayChanged = screen.refresh()
        val scaleRatio = menuSizing.updateForScreen(screen.height)
        if (scaleRatio != 1f) rebuildMenuForScale(scaleRatio)
        if (!displayChanged) return
        fitWindowsToScreen()
        // A frozen frame and its selection belong to the old orientation.
        if (isPicking()) closePickers()
        syncHighlights()
    }

    /**
     * Rebuilds the menu at the new scale so its text, controls and spacing shrink together, and
     * keeps the current window size proportional so a user-resized menu stays the same size
     * relative to the screen.
     */
    private fun rebuildMenuForScale(ratio: Float) {
        val existing = menu ?: return
        val wasAttached = menuAttached
        val highlights = ConfigRegion.entries.associateWith { existing.isHighlightShown(it) }
        imeFocus.release()
        if (wasAttached) removeMenuWindow()
        menu = null
        val rebuilt = ensureMenu()
        rebuilt.setPickingEnabled(captureActive)
        highlights.forEach { (region, shown) -> rebuilt.setHighlightShown(region, shown) }
        if (menuWidth > 0 && menuHeight > 0) {
            menuWidth = screen.fitWidth((menuWidth * ratio).toInt(), menuSizing.minWidth)
            menuHeight = screen.fitHeight((menuHeight * ratio).toInt(), menuSizing.minHeight)
            menuX = screen.clampX(menuX, menuWidth)
            menuY = screen.clampY(menuY, menuHeight)
        }
        if (wasAttached) {
            runCatching { windowManager.addView(rebuilt.root, menuParams()) }
            menuAttached = true
            syncHighlights()
        }
    }

    /** Pulls the button and menu (and shrinks the menu) back inside the current screen. */
    private fun fitWindowsToScreen() {
        buttonX = screen.clampX(buttonX, buttonWindowSize)
        buttonY = screen.clampY(buttonY, buttonWindowSize)
        updateButtonLayout()

        if (menuWidth > 0 && menuHeight > 0) {
            menuWidth = screen.fitWidth(menuWidth, menuSizing.minWidth)
            menuHeight = screen.fitHeight(menuHeight, menuSizing.minHeight)
        }
        menuX = screen.clampX(menuX, menuWidth)
        menuY = screen.clampY(menuY, menuHeight)
        updateMenuLayout()
    }

    fun attach() {
        if (attached) return
        attached = true
        captureActive = isCaptureActive()
        if (buttonX < 0 || buttonY < 0) {
            buttonX = screen.clampX(screen.width - buttonWindowSize - edgeMargin, buttonWindowSize)
            buttonY = screen.clampY(
                screen.height - buttonWindowSize - edgeMargin * 3,
                buttonWindowSize,
            )
        }
        syncButton()
    }

    fun detach() {
        attached = false
        imeFocus.clearPendingListener()
        closePickers()
        removeButtonWindow()
        removeMenuWindow()
        hideHighlights()
        expanded = false
    }

    /** Called from the service's capture-state listener. */
    fun onCaptureStateChanged(active: Boolean) {
        captureActive = active
        menu?.setPickingEnabled(active)
        if (!active) {
            closePickers()
            hideHighlights()
            ConfigRegion.entries.forEach { menu?.setHighlightShown(it, shown = false) }
            // The menu belongs to a capture session, so stopping capture closes it.
            if (expanded) collapse()
        }
        syncButton()
    }

    // region button

    private fun syncButton() {
        val visible = attached && captureActive && !expanded && !menuAttached && !isPicking()
        if (visible) attachButtonWindow() else removeButtonWindow()
    }

    private fun attachButtonWindow() {
        if (buttonAttached) {
            updateButtonLayout()
            return
        }
        val params = overlayParams(
            width = WindowManager.LayoutParams.WRAP_CONTENT,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            focusable = false,
        ).apply {
            x = buttonX
            y = buttonY
        }
        runCatching { windowManager.addView(button.root, params) }
        buttonAttached = true
    }

    private fun removeButtonWindow() {
        if (!buttonAttached) return
        runCatching { windowManager.removeView(button.root) }
        buttonAttached = false
    }

    private fun updateButtonLayout() {
        if (!buttonAttached) return
        val params = windowParamsOf(button.root) ?: return
        params.x = buttonX
        params.y = buttonY
        runCatching { windowManager.updateViewLayout(button.root, params) }
    }

    private fun moveButton(dx: Float, dy: Float) {
        if (!buttonAttached) return
        buttonX = screen.clampX(buttonX + dx.toInt(), buttonWindowSize)
        buttonY = screen.clampY(buttonY + dy.toInt(), buttonWindowSize)
        updateButtonLayout()
    }

    // endregion

    // region menu

    private fun expand() {
        if (!attached || expanded) return
        refreshScreen()
        expanded = true
        syncButton()

        val menu = ensureMenu()
        menu.setPickingEnabled(captureActive)

        if (menuWidth == 0 || menuHeight == 0) {
            // First open; later opens keep whatever size the user resized to.
            menuWidth = screen.fitWidth(menuSizing.defaultWidth, menuSizing.minWidth)
            menuHeight = screen.fitHeight(menuSizing.defaultHeight, menuSizing.minHeight)
        }

        // Grow out of the button's corner, like a FAB expanding into a sheet.
        menuX = screen.clampX(buttonX, menuWidth)
        menuY = screen.clampY(buttonY, menuHeight)

        val params = menuParams()
        runCatching { windowManager.addView(menu.root, params) }
        menuAttached = true

        menu.root.apply {
            pivotX = (buttonX - menuX - menuSizing.shadowPad).toFloat()
                .coerceIn(0f, menuWidth.toFloat())
            pivotY = (buttonY - menuY - menuSizing.shadowPad).toFloat()
                .coerceIn(0f, menuHeight.toFloat())
            scaleX = 0.85f
            scaleY = 0.85f
            alpha = 0f
            animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(EXPAND_MS)
                .start()
        }
    }

    private fun collapse() {
        if (!expanded) return
        cancelPickerHandshake()
        imeFocus.release()
        expanded = false
        val menu = menu ?: return
        if (!menuAttached) {
            syncButton()
            return
        }

        menu.root.animate()
            .scaleX(0.85f)
            .scaleY(0.85f)
            .alpha(0f)
            .setDuration(COLLAPSE_MS)
            .withEndAction {
                if (!expanded) {
                    removeMenuWindow()
                    // The circle lands where the menu was, so the pair feels like one object.
                    buttonX = screen.clampX(menuX, buttonWindowSize)
                    buttonY = screen.clampY(menuY, buttonWindowSize)
                    syncButton()
                }
            }
            .start()
    }

    private fun ensureMenu(): FloatingConfigMenu = menu ?: FloatingConfigMenu(
        context = menuSizing.context,
        onCollapse = ::collapse,
        onResize = ::resizeMenu,
        onDrag = ::moveMenu,
        onPickRegion = { region -> openRegionPicker(region) },
        onToggleRegionHighlight = { region, show -> setRegionHighlight(region, show) },
        onPickColor = ::openPointPicker,
        onStopCapture = onStopCapture,
        onRequestImeFocus = imeFocus::take,
        onReleaseImeFocus = imeFocus::release,
    ).also { menu = it }

    private fun menuParams(): WindowManager.LayoutParams =
        overlayParams(width = menuWidth, height = menuHeight, focusable = imeFocus.focusable).apply {
            x = menuX
            y = menuY
        }

    private fun removeMenuWindow() {
        imeFocus.clearPendingListener()
        val menu = menu ?: return
        if (!menuAttached) return
        menu.root.animate().cancel()
        runCatching { windowManager.removeView(menu.root) }
        menuAttached = false
        menu.root.scaleX = 1f
        menu.root.scaleY = 1f
        menu.root.alpha = 1f
    }

    /** Applies a drag of the bottom-right grip: no maximum size beyond the screen, minimum enforced. */
    private fun resizeMenu(dx: Float, dy: Float) {
        if (!menuAttached) return
        if (pickerFrames.isPending) cancelPickerHandshake()
        // Sub-pixel deltas are carried over, so a slow drag does not round away to nothing.
        resizeCarryX += dx
        resizeCarryY += dy
        val stepX = resizeCarryX.toInt()
        val stepY = resizeCarryY.toInt()
        resizeCarryX -= stepX
        resizeCarryY -= stepY

        menuWidth = screen.fitWidthAt(menuX, menuWidth + stepX, menuSizing.minWidth)
        menuHeight = screen.fitHeightAt(menuY, menuHeight + stepY, menuSizing.minHeight)
        updateMenuLayout()
    }

    /** Applies a drag of the menu header, keeping the whole menu on screen. */
    private fun moveMenu(dx: Float, dy: Float) {
        if (!menuAttached) return
        if (pickerFrames.isPending) cancelPickerHandshake()
        moveCarryX += dx
        moveCarryY += dy
        val stepX = moveCarryX.toInt()
        val stepY = moveCarryY.toInt()
        moveCarryX -= stepX
        moveCarryY -= stepY

        val nextX = screen.clampX(menuX + stepX, menuWidth)
        val nextY = screen.clampY(menuY + stepY, menuHeight)
        if (nextX == menuX && nextY == menuY) return
        menuX = nextX
        menuY = nextY
        updateMenuLayout()
    }

    /** Applies the host's menu size and position to the attached menu window. */
    private fun updateMenuLayout() {
        val menu = menu ?: return
        if (!menuAttached) return
        val params = windowParamsOf(menu.root) ?: return
        params.width = menuWidth
        params.height = menuHeight
        params.x = menuX
        params.y = menuY
        runCatching { windowManager.updateViewLayout(menu.root, params) }
    }

    // endregion

    // region pickers

    private fun openRegionPicker(region: ConfigRegion) {
        if (!attached || !captureActive || isPicking()) return
        pickerFrames.request { frame ->
            val picker = RegionPickerOverlay(
                context = themedContext,
                windowManager = windowManager,
                screenBounds = screen.bounds,
                frame = frame,
                onConfirm = { rect ->
                    val picked = PixelRegion(rect.left, rect.top, rect.width(), rect.height())
                    Config.setRegion(region, picked)
                    val menu = ensureMenu()
                    // A changed region invalidates its old highlight and resets the Show/Hide button.
                    menu.setHighlightShown(region, shown = false)
                    applyHighlight(region, show = false)
                    menu.renderRegions()
                    closePickers()
                },
                onCancel = ::closePickers,
            )
            // Assigned first so isPicking() already hides the collapsed button.
            regionPicker = picker
            picker.show()
        }
    }

    private fun openPointPicker() {
        if (!attached || !captureActive || isPicking()) return
        pickerFrames.request { frame ->
            val picker = PointPickerOverlay(
                context = themedContext,
                windowManager = windowManager,
                screenBounds = screen.bounds,
                frame = frame,
                onConfirm = { color ->
                    Config.fishColor = color
                    ensureMenu().renderColor()
                    closePickers()
                },
                onCancel = ::closePickers,
            )
            pointPicker = picker
            picker.show()
        }
    }

    /** The picker covers the whole screen, so the menu and any region highlights step aside. */
    private fun hideMenuForPicker() {
        imeFocus.release()
        removeMenuWindow()
        hideHighlights()
        syncButton()
    }

    private fun closePickers() {
        cancelPickerHandshake()
        regionPicker?.dismiss()
        regionPicker = null
        pointPicker?.dismiss()
        pointPicker = null
        if (attached && expanded && !menuAttached) {
            val menu = menu ?: return
            menuX = screen.clampX(menuX, menuWidth)
            menuY = screen.clampY(menuY, menuHeight)
            runCatching { windowManager.addView(menu.root, menuParams()) }
            menuAttached = true
            menu.root.apply {
                alpha = 0f
                animate().alpha(1f).setDuration(PICKER_RETURN_MS).start()
            }
        }
        syncHighlights()
        syncButton()
    }

    /** Drops an in-flight picker handshake; its late frames are recycled. */
    private fun cancelPickerHandshake() {
        pickerFrames.cancel()
        menu?.hidePickerMarker()
    }

    /** Shows or hides one region's display-only rectangle and syncs its Show/Hide button. */
    private fun setRegionHighlight(region: ConfigRegion, show: Boolean) {
        val menu = menu ?: return
        applyHighlight(region, show)
        menu.setHighlightShown(region, show)
    }

    private fun applyHighlight(region: ConfigRegion, show: Boolean) {
        val highlight = highlights.getValue(region)
        val selected = Config.region(region).takeUnless { it.isEmpty }
        if (show && selected != null && captureActive) {
            highlight.show(
                Rect(
                    selected.x,
                    selected.y,
                    selected.x + selected.width,
                    selected.y + selected.height,
                ),
                RegionHighlight.accentFor(themedContext),
            )
        } else {
            highlight.hide()
        }
    }

    private fun syncHighlights() {
        val menu = menu ?: return
        ConfigRegion.entries.forEach { applyHighlight(it, show = menu.isHighlightShown(it)) }
    }

    private fun hideHighlights() {
        highlights.values.forEach { it.hide() }
    }

    private fun isPicking(): Boolean =
        pickerFrames.isPending || regionPicker != null || pointPicker != null

    // endregion

    private fun overlayParams(
        width: Int,
        height: Int,
        focusable: Boolean,
    ): WindowManager.LayoutParams {
        // NO_LIMITS keeps x/y in absolute screen space, matching the picker windows' bounds.
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            // FLAG_ALT_FOCUSABLE_IM must stay clear: on a focusable window it inverts
            // FLAG_NOT_FOCUSABLE for IME purposes and blocks the soft keyboard.
            (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        return WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
    }

    private fun windowParamsOf(view: View): WindowManager.LayoutParams? =
        runCatching { view.layoutParams as? WindowManager.LayoutParams }.getOrNull()

    private fun toast(messageRes: Int) {
        Toast.makeText(themedContext, messageRes, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val EXPAND_MS = 180L
        const val COLLAPSE_MS = 140L
        const val PICKER_RETURN_MS = 120L
    }
}
