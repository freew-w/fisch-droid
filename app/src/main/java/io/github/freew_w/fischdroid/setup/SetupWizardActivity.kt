package io.github.freew_w.fischdroid.setup

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import io.github.freew_w.fischdroid.R
import io.github.freew_w.fischdroid.config.Config
import io.github.freew_w.fischdroid.config.PixelRegion

/**
 * First-run, four-step setup. Writes the values to [Config] and marks setup complete so the
 * wizard is skipped on later launches. It can be reopened from the main screen at any time.
 */
class SetupWizardActivity : AppCompatActivity() {

    companion object {
        private const val STEP_WELCOME = 0
        private const val STEP_BLOCKED = 1
        private const val STEP_REGION = 2
        private const val STEP_COLOR = 3
        private const val STEP_COUNT = 4

        private const val KEY_STEP = "step"
        private const val KEY_COLOR = "color"
    }

    private lateinit var progress: LinearProgressIndicator
    private lateinit var stepLabel: TextView
    private lateinit var stepWelcome: View
    private lateinit var stepBlocked: View
    private lateinit var stepRegion: View
    private lateinit var stepColor: View
    private lateinit var backButton: MaterialButton
    private lateinit var nextButton: MaterialButton
    private lateinit var blockedStatus: TextView
    private lateinit var blockedError: TextView
    private lateinit var regionStatus: TextView
    private lateinit var regionError: TextView
    private lateinit var colorStatus: TextView
    private lateinit var colorSwatch: View
    private lateinit var colorHex: TextView

    private var step = STEP_WELCOME
    private var selectedColor = 0
    private var blockedRegion = PixelRegion(0, 0, 0, 0)
    private var trackRegion = PixelRegion(0, 0, 0, 0)

    private val pickBlockedRegion = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val values = SetupActivity.results(result.data) ?: return@registerForActivityResult
        val region = values.getIntArray(SetupActivity.FIELD_ID_BLOCKED_REGION)
            ?: return@registerForActivityResult
        if (region.size != 4) return@registerForActivityResult

        blockedRegion = PixelRegion(region[0], region[1], region[2], region[3])
        updateBlockedUi()
    }

    private val pickRegion = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val values = SetupActivity.results(result.data) ?: return@registerForActivityResult
        val region = values.getIntArray(SetupActivity.FIELD_ID_REGION)
            ?: return@registerForActivityResult
        if (region.size != 4) return@registerForActivityResult

        trackRegion = PixelRegion(region[0], region[1], region[2], region[3])
        updateTrackUi(picked = true)
    }

    private val pickColor = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val values = SetupActivity.results(result.data) ?: return@registerForActivityResult
        if (!values.containsKey(SetupActivity.FIELD_ID_FISH_COLOR)) return@registerForActivityResult
        selectedColor = values.getInt(SetupActivity.FIELD_ID_FISH_COLOR)
        updateColorUi(picked = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_setup_wizard)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.wizard_root)) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        progress = findViewById(R.id.wizard_progress)
        stepLabel = findViewById(R.id.tv_step_label)
        stepWelcome = findViewById(R.id.step_welcome)
        stepBlocked = findViewById(R.id.step_blocked)
        stepRegion = findViewById(R.id.step_region)
        stepColor = findViewById(R.id.step_color)
        backButton = findViewById(R.id.btn_wizard_back)
        nextButton = findViewById(R.id.btn_wizard_next)
        blockedStatus = findViewById(R.id.tv_wizard_blocked_status)
        blockedError = findViewById(R.id.tv_wizard_blocked_error)
        regionStatus = findViewById(R.id.tv_wizard_region_status)
        regionError = findViewById(R.id.tv_wizard_region_error)
        colorStatus = findViewById(R.id.tv_wizard_color_status)
        colorSwatch = findViewById(R.id.wizard_color_swatch)
        colorHex = findViewById(R.id.tv_wizard_color_hex)

        progress.max = STEP_COUNT
        selectedColor = savedInstanceState?.getInt(KEY_COLOR, Config.fishColor) ?: Config.fishColor

        blockedRegion = PixelRegion(
            Config.blockedX,
            Config.blockedY,
            Config.blockedW,
            Config.blockedH,
        )
        updateBlockedUi()

        trackRegion = PixelRegion(
            Config.trackX,
            Config.trackY,
            Config.trackW,
            Config.trackH,
        )
        updateTrackUi(picked = false)
        updateColorUi(picked = false)

        val toolbar = findViewById<MaterialToolbar>(R.id.wizard_toolbar)
        toolbar.setNavigationOnClickListener { finish() }

        backButton.setOnClickListener {
            if (step > STEP_WELCOME) showStep(step - 1)
        }
        nextButton.setOnClickListener {
            when (step) {
                STEP_WELCOME -> showStep(STEP_BLOCKED)
                STEP_BLOCKED -> if (validateBlocked()) showStep(STEP_REGION)
                STEP_REGION -> if (validateTrackRegion()) showStep(STEP_COLOR)
                else -> finishWizard()
            }
        }

        findViewById<View>(R.id.btn_wizard_pick_blocked).setOnClickListener {
            pickBlockedRegion.launch(
                SetupActivity.intent(
                    this,
                    SetupField.region(
                        SetupActivity.FIELD_ID_BLOCKED_REGION,
                        getString(R.string.setup_field_blocked_region),
                        blockedRegion.takeIf { !it.isEmpty },
                    ),
                )
            )
        }

        findViewById<View>(R.id.btn_wizard_pick_region).setOnClickListener {
            pickRegion.launch(
                SetupActivity.intent(
                    this,
                    SetupField.region(
                        SetupActivity.FIELD_ID_REGION,
                        getString(R.string.setup_field_region),
                        trackRegion.takeIf { !it.isEmpty },
                    ),
                )
            )
        }
        findViewById<View>(R.id.btn_wizard_pick_color).setOnClickListener {
            pickColor.launch(
                SetupActivity.intent(
                    this,
                    SetupField.color(
                        SetupActivity.FIELD_ID_FISH_COLOR,
                        getString(R.string.setup_field_color),
                        selectedColor,
                    ),
                )
            )
        }

        showStep(savedInstanceState?.getInt(KEY_STEP, STEP_WELCOME) ?: STEP_WELCOME)
    }

    private fun showStep(newStep: Int) {
        step = newStep.coerceIn(STEP_WELCOME, STEP_COLOR)
        stepWelcome.isVisible = step == STEP_WELCOME
        stepBlocked.isVisible = step == STEP_BLOCKED
        stepRegion.isVisible = step == STEP_REGION
        stepColor.isVisible = step == STEP_COLOR
        progress.setProgressCompat(step + 1, true)
        stepLabel.text = getString(R.string.wizard_step_label, step + 1, STEP_COUNT)
        backButton.isVisible = step > STEP_WELCOME

        if (step == STEP_COLOR) {
            nextButton.setText(R.string.action_finish)
            nextButton.setIconResource(R.drawable.ic_check)
        } else {
            nextButton.setText(R.string.action_next)
            nextButton.setIconResource(R.drawable.ic_arrow_right)
        }
    }

    private fun updateColorUi(picked: Boolean) {
        colorHex.text = selectedColor.toHexColor()
        colorSwatch.backgroundTintList = ColorStateList.valueOf(selectedColor)
        colorStatus.text = if (picked) {
            getString(R.string.wizard_color_picked, selectedColor.toHexColor())
        } else {
            getString(R.string.wizard_color_status, selectedColor.toHexColor())
        }
    }

    private fun updateBlockedUi() {
        blockedStatus.text = getString(
            R.string.blocked_region_value,
            blockedRegion.x,
            blockedRegion.y,
            blockedRegion.width,
            blockedRegion.height,
        )
        if (!blockedRegion.isEmpty) blockedError.isVisible = false
    }

    private fun validateBlocked(): Boolean {
        val valid = !blockedRegion.isEmpty
        blockedError.isVisible = !valid
        return valid
    }

    private fun updateTrackUi(picked: Boolean) {
        regionStatus.text = if (picked) {
            getString(
                R.string.wizard_region_picked,
                trackRegion.x,
                trackRegion.y,
                trackRegion.width,
                trackRegion.height,
            )
        } else {
            getString(
                R.string.wizard_region_status,
                trackRegion.x,
                trackRegion.y,
                trackRegion.width,
                trackRegion.height,
            )
        }
        if (!trackRegion.isEmpty) regionError.isVisible = false
    }

    /** The track region is picked with the setup widget, so it is valid once a region is stored. */
    private fun validateTrackRegion(): Boolean {
        val valid = !trackRegion.isEmpty
        regionError.isVisible = !valid
        return valid
    }

    private fun finishWizard() {
        if (!validateBlocked()) {
            showStep(STEP_BLOCKED)
            return
        }
        if (!validateTrackRegion()) {
            showStep(STEP_REGION)
            return
        }

        Config.blockedX = blockedRegion.x
        Config.blockedY = blockedRegion.y
        Config.blockedW = blockedRegion.width
        Config.blockedH = blockedRegion.height
        Config.trackX = trackRegion.x
        Config.trackY = trackRegion.y
        Config.trackW = trackRegion.width
        Config.trackH = trackRegion.height
        Config.fishColor = selectedColor

        setResult(RESULT_OK)
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_STEP, step)
        outState.putInt(KEY_COLOR, selectedColor)
    }
}
