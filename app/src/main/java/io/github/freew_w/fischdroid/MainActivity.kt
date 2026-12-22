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
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import io.github.freew_w.fischdroid.services.ScreenCaptureService
import io.github.freew_w.fischdroid.services.TapService
import io.github.freew_w.fischdroid.ui.padBySystemBars
import io.github.freew_w.fischdroid.update.ApkUpdate
import io.github.freew_w.fischdroid.update.GitHubRelease
import io.github.freew_w.fischdroid.update.LatestRelease
import io.github.freew_w.fischdroid.update.UpdateException
import io.github.freew_w.fischdroid.update.VersionName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var updateCheckInFlight = false
    private var pendingRelease: LatestRelease? = null
    private var downloadDialog: AlertDialog? = null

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
                R.id.action_check_updates -> {
                    checkForUpdates(manual = true)
                    true
                }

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
        if (savedInstanceState == null) checkForUpdates(manual = false)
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
        pendingRelease?.let { release ->
            if (packageManager.canRequestPackageInstalls()) {
                pendingRelease = null
                startUpdate(release)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        downloadDialog?.dismiss()
        downloadDialog = null
        super.onDestroy()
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

    private fun checkForUpdates(manual: Boolean) {
        if (updateCheckInFlight) return
        updateCheckInFlight = true
        scope.launch {
            val release = try {
                GitHubRelease.fetchLatest()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateCheckInFlight = false
                if (manual) toast(R.string.update_error_check)
                return@launch
            }
            updateCheckInFlight = false
            val current = currentVersionName()
            if (release != null && VersionName.isNewer(release.versionName, current)) {
                showUpdateAvailable(release, current)
            } else if (manual) {
                toast(if (release == null) R.string.update_error_check else R.string.update_up_to_date)
            }
        }
    }

    private fun showUpdateAvailable(release: LatestRelease, current: String) {
        if (isFinishing || isDestroyed) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.update_available_title)
            .setMessage(getString(R.string.update_available_message, release.versionName, current))
            .setPositiveButton(R.string.update_now) { _, _ -> promptInstallPermission(release) }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }

    private fun promptInstallPermission(release: LatestRelease) {
        if (packageManager.canRequestPackageInstalls()) {
            startUpdate(release)
            return
        }
        pendingRelease = release
        toast(R.string.update_allow_install)
        startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
        )
    }

    private fun startUpdate(release: LatestRelease) {
        val progress = LinearProgressIndicator(this).apply {
            isIndeterminate = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val container = FrameLayout(this).apply { addView(progress) }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.update_downloading)
            .setView(container)
            .setCancelable(false)
            .show()
        downloadDialog = dialog

        scope.launch {
            try {
                val file = ApkUpdate.download(this@MainActivity, release) { percent ->
                    runOnUiThread {
                        progress.isIndeterminate = false
                        progress.setProgressCompat(percent, true)
                    }
                }
                withContext(Dispatchers.IO) {
                    ApkUpdate.verify(this@MainActivity, file, release.apkSha256)
                }
                ApkUpdate.install(this@MainActivity, file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UpdateException) {
                toast(e.messageRes)
            } catch (e: Exception) {
                toast(R.string.update_error_download)
            } finally {
                if (downloadDialog === dialog) downloadDialog = null
                dialog.dismiss()
            }
        }
    }

    private fun currentVersionName(): String {
        @Suppress("DEPRECATION")
        return packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    }

    private fun toast(messageRes: Int) {
        Toast.makeText(this, messageRes, Toast.LENGTH_LONG).show()
    }
}
