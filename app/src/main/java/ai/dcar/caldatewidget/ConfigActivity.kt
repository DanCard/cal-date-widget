package ai.dcar.caldatewidget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import ai.dcar.caldatewidget.databinding.ActivityConfigBinding
import ai.dcar.caldatewidget.databinding.WidgetDateBinding
import java.util.Date
import java.util.Locale

class ConfigActivity : AppCompatActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var binding: ActivityConfigBinding
    private lateinit var previewBinding: WidgetDateBinding // Binding for the included layout
    private lateinit var prefsManager: PrefsManager
    private lateinit var stateManager: SettingsStateManager

    // Undo Stack
    // Managed by SettingsStateManager
    private var isRestoring = false // Flag to prevent loops during undo

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 1. Setup Result
        setResult(Activity.RESULT_CANCELED)

        // 2. Get Widget ID
        val extras = intent.extras
        if (extras != null) {
            appWidgetId = extras.getInt(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID
            )
        }
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        // 3. Inflate & Bind
        binding = ActivityConfigBinding.inflate(layoutInflater)
        setContentView(binding.root)
        
        // Manually bind the included layout
        val includedView = binding.root.findViewById<View>(R.id.preview_widget)
        previewBinding = WidgetDateBinding.bind(includedView)

        prefsManager = PrefsManager(this)
        
        // 4. Load Settings
        val initialSettings = prefsManager.loadSettings(appWidgetId)
        stateManager = SettingsStateManager(initialSettings)
        
        updateUIFromSettings(stateManager.currentSettings)
        updatePreview() // Initial render

        // 5. Listeners
        setupListeners()
        
        // Return OK result immediately so if they back out, it keeps the widget (since we auto-save)
        val resultValue = Intent().apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
        setResult(Activity.RESULT_OK, resultValue)
    }

    override fun onResume() {
        super.onResume()
        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            val appWidgetManager = AppWidgetManager.getInstance(this)
            DateWidgetProvider.updateAppWidget(this, appWidgetManager, appWidgetId)
            MidnightRefreshScheduler.ensureScheduled(this)
            updatePreview()
        }
        BatteryOptimizationHelper.updateVisibility(findViewById(R.id.battery_optimization_container))
    }

    private fun setupListeners() {
        // Date Format Spinner
        binding.spinnerDateFormat.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (isRestoring) return

                val count = parent?.count ?: return
                if (isCustomFormatPosition(position, count)) {
                    binding.etCustomFormat.visibility = View.VISIBLE
                    // Don't update settings yet, wait for text input
                } else {
                    binding.etCustomFormat.visibility = View.GONE
                    val selected = parent.getItemAtPosition(position).toString()
                    if (selected != stateManager.currentSettings.dateFormat) {
                        isRestoring = true
                        binding.etCustomFormat.setText("")
                        isRestoring = false
                        // pushToUndo handled by stateManager
                        val newSettings = stateManager.currentSettings.copy(dateFormat = selected)
                        updateSettings(newSettings, pushUndo = true)
                    }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // Custom Format Text
        binding.etCustomFormat.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                stateManager.beginChangeSession()
            } else {
                stateManager.endChangeSession()
            }
        }

        binding.etCustomFormat.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isRestoring) return
                val custom = s.toString()
                if (custom.isEmpty() || custom == stateManager.currentSettings.dateFormat) return
                stateManager.beginChangeSession()
                val newSettings = stateManager.currentSettings.copy(dateFormat = custom)
                stateManager.applySessionChange(newSettings)
                saveAndBroadcast()
            }
        })

        // Back Button
        binding.btnBack.setOnClickListener {
            finish()
        }

        // Undo Button
        binding.btnUndo.setOnClickListener {
            if (stateManager.undo()) {
                isRestoring = true
                updateUIFromSettings(stateManager.currentSettings)
                updatePreview()
                saveAndBroadcast() 
                isRestoring = false
                updateUndoButton()
            }
        }

        // Color Pickers
        binding.btnPickTextColor.setOnClickListener { ColorPickerDialog.show(this, getString(R.string.label_text_color), stateManager.currentSettings.textColor) { color ->
            val newSettings = stateManager.currentSettings.copy(textColor = color)
            updateSettings(newSettings)
        }}

        binding.btnPickBgColor.setOnClickListener { ColorPickerDialog.show(this, getString(R.string.label_bg_color), stateManager.currentSettings.bgColor) { color ->
            val alpha = Color.alpha(stateManager.currentSettings.bgColor)
            val newColorWithOldAlpha = (color and 0x00FFFFFF) or (alpha shl 24)
            val newSettings = stateManager.currentSettings.copy(bgColor = newColorWithOldAlpha)
            updateSettings(newSettings)
        }}

        binding.btnPickShadowColor.setOnClickListener { ColorPickerDialog.show(this, getString(R.string.label_shadow_color), stateManager.currentSettings.shadowColor) { color ->
            val newSettings = stateManager.currentSettings.copy(shadowColor = color)
            updateSettings(newSettings)
        }}

        binding.btnPickDayNumberColor.setOnClickListener { ColorPickerDialog.show(this, getString(R.string.label_day_number_color), stateManager.currentSettings.dayNumberColor) { color ->
            val newSettings = stateManager.currentSettings.copy(dayNumberColor = color)
            updateSettings(newSettings)
        }}

        // Opacity Seekbar (controls BG Alpha)
        binding.seekbarBgOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                   val baseColor = stateManager.currentSettings.bgColor and 0x00FFFFFF
                   val newColor = baseColor or (progress shl 24)
                   val newSettings = stateManager.currentSettings.copy(bgColor = newColor)
                   // Update view but don't save/push yet
                   stateManager.updateSettings(newSettings, pushToUndo = false)
                   updatePreview()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                stateManager.beginChangeSession()
            }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                saveAndBroadcast()
                stateManager.endChangeSession()
                updateUndoButton()
            }
        })

        BatteryOptimizationHelper.bind(
            findViewById(R.id.battery_optimization_container),
            findViewById(R.id.btn_battery_optimization)
        )

        binding.btnReportBug.setOnClickListener {
            val intent = Intent(this, BugReportActivity::class.java)
            startActivity(intent)
        }
    }
    
    private fun updateSettings(newSettings: PrefsManager.WidgetSettings, pushUndo: Boolean = true) {
        stateManager.updateSettings(newSettings, pushToUndo = pushUndo)
        saveAndBroadcast()
    }

    private fun updateUndoButton() {
        binding.btnUndo.isEnabled = stateManager.canUndo()
    }

    private fun saveAndBroadcast() {
        
        prefsManager.saveSettings(appWidgetId, stateManager.currentSettings)
        
        // Update Widget
        val appWidgetManager = AppWidgetManager.getInstance(this)
        DateWidgetProvider.updateAppWidget(this, appWidgetManager, appWidgetId)
        
        // Also update preview here just in case
        updatePreview()
        updateUndoButton()
    }

    private fun isCustomFormatPosition(position: Int, count: Int): Boolean {
        return count > 0 && position == count - 1
    }

    private fun updateUIFromSettings(settings: PrefsManager.WidgetSettings) {
        // Date Format (the final item in date_formats is the localized "Custom" option)
        val formats = resources.getStringArray(R.array.date_formats)
        val customIndex = formats.lastIndex
        val presetIndex = (0 until customIndex).indexOfFirst { formats[it] == settings.dateFormat }
        if (presetIndex >= 0) {
            binding.spinnerDateFormat.setSelection(presetIndex)
            binding.etCustomFormat.visibility = View.GONE
            binding.etCustomFormat.setText("")
        } else {
            binding.spinnerDateFormat.setSelection(customIndex)
            binding.etCustomFormat.visibility = View.VISIBLE
            val displayedCustom = if (settings.dateFormat == formats[customIndex]) "" else settings.dateFormat
            binding.etCustomFormat.setText(displayedCustom)
        }

        // Colors Preview
        binding.previewTextColor.setBackgroundColor(settings.textColor)
        binding.previewBgColor.setBackgroundColor(settings.bgColor)
        binding.previewShadowColor.setBackgroundColor(settings.shadowColor)
        binding.previewDayNumberColor.setBackgroundColor(settings.dayNumberColor)

        // Opacity
        binding.seekbarBgOpacity.progress = Color.alpha(settings.bgColor)
    }

    private fun updatePreview() {
        // Apply settings to previewBinding
        val settings = stateManager.currentSettings
        
        // Date Text (with the day-of-month styled bigger + accent color, matching the widget)
        val formatted = DateWidgetText.format(settings.dateFormat, Date(), Locale.getDefault())
        previewBinding.widgetDateText.maxLines = DateWidgetProvider.desiredMaxLines(formatted.text)
        previewBinding.widgetDateText.text = DateWidgetText.applyDayStyle(
            formatted.text, formatted.dayRange, settings.dayNumberColor, DateWidgetText.DEFAULT_DAY_SIZE_FACTOR
        )

        // Colors
        previewBinding.widgetDateText.setTextColor(settings.textColor)
        previewBinding.widgetRoot.setBackgroundColor(settings.bgColor)
        
        // Shadow
        previewBinding.widgetDateText.setShadowLayer(3f, 3f, 3f, settings.shadowColor)
        
        // Update small color previews in UI
        binding.previewTextColor.setBackgroundColor(settings.textColor)
        binding.previewBgColor.setBackgroundColor(settings.bgColor)
        binding.previewShadowColor.setBackgroundColor(settings.shadowColor)
        binding.previewDayNumberColor.setBackgroundColor(settings.dayNumberColor)
    }
}
