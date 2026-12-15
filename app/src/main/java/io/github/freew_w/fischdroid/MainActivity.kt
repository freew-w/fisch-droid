package io.github.freew_w.fischdroid

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import io.github.freew_w.fischdroid.services.ScreenCaptureService
import io.github.freew_w.fischdroid.services.TapService
import io.github.freew_w.fischdroid.ui.padBySystemBars

class MainActivity : AppCompatActivity() {
    /** Setup stages shown by the hero card, in the order the user has to satisfy them. */
    private enum class HeroStage { ACCESSIBILITY, CAPTURE, READY }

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.main).padBySystemBars()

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

        renderStatus()
    }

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
        val textColor: Int
        when (stage) {
            HeroStage.ACCESSIBILITY -> {
                titleRes = R.string.home_hero_accessibility_title
                bodyRes = if (capturing) {
                    R.string.home_hero_accessibility_body_capturing
                } else {
                    R.string.home_hero_accessibility_body
                }
                cardColor = R.color.md_error_container
                textColor = R.color.md_on_error_container
            }

            HeroStage.CAPTURE -> {
                titleRes = R.string.home_hero_capture_title
                bodyRes = R.string.home_hero_capture_body
                cardColor = R.color.md_tertiary_container
                textColor = R.color.md_on_tertiary_container
            }

            HeroStage.READY -> {
                titleRes = R.string.home_hero_title
                bodyRes = R.string.home_hero_body
                cardColor = R.color.md_primary_container
                textColor = R.color.md_on_primary_container
            }
        }

        findViewById<MaterialCardView>(R.id.card_hero).setCardBackgroundColor(
            ContextCompat.getColor(this, cardColor)
        )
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
}
