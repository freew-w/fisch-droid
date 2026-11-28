package io.github.freew_w.fischdroid

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Rect
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputLayout
import io.github.freew_w.fischdroid.config.Config
import io.github.freew_w.fischdroid.config.PixelRegion
import io.github.freew_w.fischdroid.services.ScreenCaptureService
import io.github.freew_w.fischdroid.services.TapService
import io.github.freew_w.fischdroid.setup.SetupActivity
import io.github.freew_w.fischdroid.setup.SetupField
import io.github.freew_w.fischdroid.setup.SetupWizardActivity
import io.github.freew_w.fischdroid.setup.toHexColor

class MainActivity : AppCompatActivity() {
    /** Setup stages shown by the hero card, in the order the user has to satisfy them. */
    private enum class HeroStage { ACCESSIBILITY, CAPTURE, READY }

    private val boundFields = mutableListOf<Pair<EditText, () -> Any?>>()

    /**
     * The themed (stateful) tints of the idle capture button, captured before the first render so
     * the disabled state keeps Material's grayed-out look instead of a flat overridden color.
     */
    private var idleBackgroundTint: ColorStateList? = null
    private var idleContentColor: ColorStateList? = null
    private var idleIconTint: ColorStateList? = null

    /** Re-renders the hero whenever the capture service starts or stops. */
    private val captureStateListener: (Boolean) -> Unit = { renderStatus() }

    private val startMediaProjection = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            startForegroundService(
                ScreenCaptureService.startIntent(this, result.resultCode, data)
            )
        }
    }

    private val requestNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        launchScreenCapture()
    }

    private val wizardLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        updateConfigUi()
    }

    private val setupLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val values = SetupActivity.results(result.data) ?: return@registerForActivityResult

        values.getIntArray(SetupActivity.FIELD_ID_REGION)?.takeIf { it.size == 4 }?.let { region ->
            Config.trackRegion = PixelRegion(region[0], region[1], region[2], region[3])
        }
        values.getIntArray(SetupActivity.FIELD_ID_BLOCKED_REGION)?.takeIf { it.size == 4 }
            ?.let { region ->
                Config.blockedRegion = PixelRegion(region[0], region[1], region[2], region[3])
            }
        if (values.containsKey(SetupActivity.FIELD_ID_FISH_COLOR)) {
            Config.fishColor = values.getInt(SetupActivity.FIELD_ID_FISH_COLOR)
        }

        updateConfigUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            // Padding the root (not the scroll view) because the app-bar behavior shrinks the
            // scroll view to the padded parent, which keeps its reported height equal to the
            // visible viewport and therefore keeps requestRectangleOnScreen() accurate.
            val bottom = maxOf(systemBars.bottom, ime.bottom)
            if (v.paddingBottom != bottom) {
                v.setPadding(systemBars.left, systemBars.top, systemBars.right, bottom)
                // Shrinking the viewport for the keyboard is a layout change, not a scroll, so the
                // edited field has to be brought into view explicitly.
                if (ime.bottom > systemBars.bottom) revealFocusedField()
            }
            insets
        }

        // Back dismisses the editor before it leaves the screen: the first press only drops the
        // field's focus, a second one exits.
        onBackPressedDispatcher.addCallback(this) {
            val focused = currentFocus as? EditText
            if (focused == null) {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            } else {
                focused.clearFocus()
            }
        }

        findViewById<MaterialToolbar>(R.id.toolbar).setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_github -> {
                    startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/freew-w/fisch-droid"),
                        )
                    )
                    true
                }

                R.id.action_setup_wizard -> {
                    wizardLauncher.launch(Intent(this, SetupWizardActivity::class.java))
                    true
                }

                else -> false
            }
        }

        findViewById<View>(R.id.btn_enable_accessibility_service).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, R.string.enable_accessibility_hint, Toast.LENGTH_LONG).show()
        }

        findViewById<View>(R.id.btn_toggle_capture).setOnClickListener {
            if (ScreenCaptureService.isActive) {
                startService(ScreenCaptureService.stopIntent(this))
            } else {
                requestNotificationsThenCapture()
            }
        }
        findViewById<MaterialButton>(R.id.btn_toggle_capture).run {
            idleBackgroundTint = backgroundTintList
            idleContentColor = textColors
            idleIconTint = iconTint
        }

        findViewById<View>(R.id.btn_pick_track_region).setOnClickListener {
            openRegionPicker()
        }

        findViewById<View>(R.id.btn_pick_fish_color).setOnClickListener {
            openColorPicker()
        }

        findViewById<View>(R.id.btn_pick_blocked_region).setOnClickListener {
            openBlockedRegionPicker()
        }

        bindConfigField(
            findViewById(R.id.et_rod_control),
            get = { Config.rodControl },
            parse = String::toFloatOrNull,
            check = { it >= -0.3f },
            set = { Config.rodControl = it },
        )
        bindConfigField(
            findViewById(R.id.et_position_gain),
            get = { Config.positionGain },
            parse = String::toFloatOrNull,
            check = { it >= 0 },
            set = { Config.positionGain = it },
        )
        bindConfigField(
            findViewById(R.id.et_velocity_gain),
            get = { Config.velocityGain },
            parse = String::toFloatOrNull,
            check = { it >= 0 },
            set = { Config.velocityGain = it },
        )
        bindConfigField(
            findViewById(R.id.et_switch_band),
            get = { Config.switchBand },
            parse = String::toFloatOrNull,
            check = { it >= 0 },
            set = { Config.switchBand = it },
        )

        updateConfigUi()
        renderStatus()

        if (savedInstanceState == null && !isSetupComplete) {
            wizardLauncher.launch(Intent(this, SetupWizardActivity::class.java))
        }
    }

    /**
     * The wizard is the only way to fill the configuration, and every value it collects is
     * mandatory, so completion is the picked values themselves rather than a separate flag: the
     * wizard reopens until both regions are stored.
     */
    private val isSetupComplete: Boolean
        get() = !Config.trackRegion.isEmpty && !Config.blockedRegion.isEmpty

    override fun onStart() {
        super.onStart()
        ScreenCaptureService.addStateListener(captureStateListener)
    }

    override fun onStop() {
        ScreenCaptureService.removeStateListener(captureStateListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // Picks up an accessibility toggle the user just made in system settings.
        renderStatus()
    }

    private fun openRegionPicker() {
        setupLauncher.launch(
            SetupActivity.intent(
                this,
                SetupField.region(
                    SetupActivity.FIELD_ID_REGION,
                    getString(R.string.setup_field_region),
                    Config.trackRegion,
                ),
            )
        )
    }

    private fun openBlockedRegionPicker() {
        setupLauncher.launch(
            SetupActivity.intent(
                this,
                SetupField.region(
                    SetupActivity.FIELD_ID_BLOCKED_REGION,
                    getString(R.string.setup_field_blocked_region),
                    Config.blockedRegion,
                ),
            )
        )
    }

    private fun openColorPicker() {
        setupLauncher.launch(
            SetupActivity.intent(
                this,
                SetupField.color(
                    SetupActivity.FIELD_ID_FISH_COLOR,
                    getString(R.string.setup_field_color),
                    Config.fishColor,
                ),
            )
        )
    }

    private fun updateConfigUi() {
        // The fish color card
        val color = Config.fishColor
        findViewById<View>(R.id.fish_color_swatch).backgroundTintList =
            ColorStateList.valueOf(color)
        findViewById<TextView>(R.id.tv_fish_color_hex).text = color.toHexColor()

        // The blocked region is mandatory, so it always has a picked value to show.
        val blocked = Config.blockedRegion
        findViewById<TextView>(R.id.tv_blocked_region).text = getString(
            R.string.blocked_region_value,
            blocked.x,
            blocked.y,
            blocked.width,
            blocked.height,
        )

        // The track region is picked with the setup widget, so it is shown, never typed.
        val track = Config.trackRegion
        findViewById<TextView>(R.id.tv_track_region).text = getString(
            R.string.track_region_value,
            track.x,
            track.y,
            track.width,
            track.height,
        )

        // The minigame fields
        boundFields.forEach { (view, get) ->
            view.setText(get().toString())
        }
    }

    /**
     * Paints the hero card with the current setup stage: red until the accessibility service is
     * enabled, sand until capture is running, sea-blue once the macro can actually fish.
     */
    private fun renderStatus() {
        val accessibilityEnabled = TapService.isEnabled(this)
        val capturing = ScreenCaptureService.isActive
        val stage = when {
            !accessibilityEnabled -> HeroStage.ACCESSIBILITY
            !capturing -> HeroStage.CAPTURE
            else -> HeroStage.READY
        }

        val titleRes: Int
        val bodyRes: Int
        val cardColor: Int
        val badgeColor: Int
        val badgeIconColor: Int
        val textColor: Int
        val iconRes: Int
        when (stage) {
            HeroStage.ACCESSIBILITY -> {
                titleRes = R.string.home_hero_accessibility_title
                bodyRes = if (capturing) {
                    R.string.home_hero_accessibility_body_capturing
                } else {
                    R.string.home_hero_accessibility_body
                }
                cardColor = R.color.md_error_container
                badgeColor = R.color.md_error
                badgeIconColor = R.color.md_on_error
                textColor = R.color.md_on_error_container
                iconRes = R.drawable.ic_android
            }

            HeroStage.CAPTURE -> {
                titleRes = R.string.home_hero_capture_title
                bodyRes = R.string.home_hero_capture_body
                cardColor = R.color.md_tertiary_container
                badgeColor = R.color.md_tertiary
                badgeIconColor = R.color.md_on_tertiary
                textColor = R.color.md_on_tertiary_container
                iconRes = R.drawable.ic_play
            }

            HeroStage.READY -> {
                titleRes = R.string.home_hero_title
                bodyRes = R.string.home_hero_body
                cardColor = R.color.md_primary_container
                badgeColor = R.color.md_primary
                badgeIconColor = R.color.md_on_primary
                textColor = R.color.md_on_primary_container
                iconRes = R.drawable.ic_fish
            }
        }

        findViewById<MaterialCardView>(R.id.card_hero).setCardBackgroundColor(
            ContextCompat.getColor(this, cardColor)
        )
        val badge = findViewById<AppCompatImageView>(R.id.hero_badge)
        badge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, badgeColor))
        badge.imageTintList =
            ColorStateList.valueOf(ContextCompat.getColor(this, badgeIconColor))
        badge.setImageResource(iconRes)

        val resolvedTextColor = ContextCompat.getColor(this, textColor)
        findViewById<TextView>(R.id.tv_hero_title).apply {
            setText(titleRes)
            setTextColor(resolvedTextColor)
        }
        findViewById<TextView>(R.id.tv_hero_body).apply {
            setText(bodyRes)
            setTextColor(resolvedTextColor)
        }

        renderCaptureButton(capturing, accessibilityEnabled)
    }

    /**
     * One button serves both actions because only one of them is ever available: it starts capture
     * once accessibility is on and turns into a tonal "Stop capture" while a session runs. The idle
     * state restores the style's own stateful tints, so a gated button still grays out.
     */
    private fun renderCaptureButton(capturing: Boolean, accessibilityEnabled: Boolean) {
        val toggle = findViewById<MaterialButton>(R.id.btn_toggle_capture)
        toggle.isEnabled = capturing || accessibilityEnabled
        if (capturing) {
            val onContainer = ContextCompat.getColor(this, R.color.md_on_secondary_container)
            toggle.setText(R.string.stop_screen_capture)
            toggle.setIconResource(R.drawable.ic_stop)
            toggle.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.md_secondary_container)
            )
            toggle.setTextColor(onContainer)
            toggle.iconTint = ColorStateList.valueOf(onContainer)
        } else {
            toggle.setText(R.string.start_screen_capture)
            toggle.setIconResource(R.drawable.ic_play)
            toggle.backgroundTintList = idleBackgroundTint
            toggle.setTextColor(idleContentColor)
            toggle.iconTint = idleIconTint
        }
    }

    private fun requestNotificationsThenCapture() {
        if (!TapService.isEnabled(this)) {
            showAccessibilityRequired()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchScreenCapture()
        }
    }

    private fun launchScreenCapture() {
        if (!TapService.isEnabled(this)) {
            showAccessibilityRequired()
            return
        }

        val manager = getSystemService(MediaProjectionManager::class.java)
        startMediaProjection.launch(manager.createScreenCaptureIntent())
    }

    private fun showAccessibilityRequired() {
        Toast.makeText(this, R.string.capture_requires_accessibility, Toast.LENGTH_LONG).show()
        renderStatus()
    }

    /**
     * Any touch that does not land on the focused field drops its focus, so a tap on a background,
     * another card, a button or the toolbar commits the edit through [bindConfigField]'s save path.
     * A drag counts as well, so scrolling the page while editing dismisses the keyboard. Runs
     * before dispatch so the touched view still receives its own events.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val focused = currentFocus as? EditText
            if (focused != null && !containsScreenPoint(focused, event.rawX, event.rawY)) {
                focused.clearFocus()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun containsScreenPoint(view: View, rawX: Float, rawY: Float): Boolean {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return rawX >= location[0] && rawX < location[0] + view.width &&
                rawY >= location[1] && rawY < location[1] + view.height
    }

    /**
     * Scrolls the edited field (with its floating hint) above the keyboard. It stays a no-op when
     * the field is already fully visible.
     */
    private fun revealFocusedField(field: View? = currentFocus) {
        val focused = field ?: return
        val target = (focused.parent as? View)?.takeIf { it is TextInputLayout } ?: focused
        findViewById<View>(R.id.scroll_main).doOnLayout {
            // After the IME padding is laid out, otherwise the viewport height is still the old one.
            it.post {
                val rect = Rect(0, 0, target.width, target.height)
                rect.bottom += resources.getDimensionPixelSize(R.dimen.space_l)
                target.requestRectangleOnScreen(rect, true)
            }
        }
    }

    /**
     * Shows [get]'s current value and writes a parsed value back when the field loses focus.
     * Invalid or empty input leaves the stored value untouched and restores the field text.
     */
    private fun <T> bindConfigField(
        view: EditText,
        get: () -> T,
        parse: (String) -> T?,
        check: (T) -> Boolean,
        set: (T) -> Unit,
    ) {
        boundFields += view to get

        view.setText(get().toString())
        view.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                view.selectAll()
                // The keyboard may already be up when switching fields, in which case no inset
                // change fires to do this.
                revealFocusedField(view)
                return@OnFocusChangeListener
            }

            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(view.windowToken, 0)

            val value = parse(view.text.toString().trim())
            if (value == null || !check(value)) {
                Toast.makeText(this, R.string.invalid_config_value, Toast.LENGTH_SHORT).show()
            } else {
                set(value)
            }
            view.setText(get().toString())
        }
        // The IME's Done key only hides the keyboard and keeps focus, so drop focus explicitly to
        // run the same save path above.
        view.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                v.clearFocus()
                true
            } else {
                false
            }
        }
    }
}