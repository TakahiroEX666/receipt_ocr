package com.aksonocr.receipt.ui

import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.aksonocr.receipt.ReceiptApp
import com.aksonocr.receipt.ai.AiPreset
import com.aksonocr.receipt.ai.AiPresets
import com.aksonocr.receipt.ai.AiSettings

/**
 * AI settings: provider preset, base URL, model, API key (encrypted at rest), the offline switch
 * and the consent that has to be given before any image leaves the device.
 */
class SettingsActivity : ComponentActivity() {

    private val app: ReceiptApp get() = application as ReceiptApp

    private lateinit var presetSpinner: Spinner
    private lateinit var baseUrlField: EditText
    private lateinit var modelField: EditText
    private lateinit var keyField: EditText
    private lateinit var offlineSwitch: CheckBox
    private lateinit var consentSwitch: CheckBox
    private lateinit var autoCaptureSwitch: CheckBox
    private lateinit var keyStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = app.settingsStore.load()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }

        content.addView(label("AI Provider"))
        presetSpinner = Spinner(this)
        content.addView(presetSpinner)

        content.addView(label("Base URL"))
        baseUrlField = field(settings.baseUrl, InputType.TYPE_TEXT_VARIATION_URI)
        content.addView(baseUrlField)

        content.addView(label("Model"))
        modelField = field(settings.model, InputType.TYPE_CLASS_TEXT)
        content.addView(modelField)

        content.addView(label("API key"))
        keyField = field("", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
            hint = "เว้นว่างไว้ = ไม่เปลี่ยนคีย์เดิม"
        }
        content.addView(keyField)
        keyStatus = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.DKGRAY)
            text = if (app.keyStore.hasKey()) "มีคีย์เก็บไว้แล้ว (เข้ารหัสในเครื่อง)" else "ยังไม่มีคีย์"
        }
        content.addView(keyStatus)

        offlineSwitch = CheckBox(this).apply {
            text = "ออฟไลน์เท่านั้น (ไม่ส่งภาพออกจากเครื่อง)"
            isChecked = settings.offlineOnly
        }
        content.addView(offlineSwitch)

        autoCaptureSwitch = CheckBox(this).apply {
            text = "ถ่ายอัตโนมัติเมื่อพร้อม (3 วินาที)"
            isChecked = settings.autoCaptureSeconds > 0
        }
        content.addView(autoCaptureSwitch)

        consentSwitch = CheckBox(this).apply {
            text = "ยินยอมให้ส่งภาพ crop ไปยังผู้ให้บริการ AI ที่เลือกไว้"
            isChecked = settings.consentGiven
            setOnCheckedChangeListener { _, checked ->
                if (checked) app.settingsStore.setConsent(true)
            }
        }
        content.addView(consentSwitch)

        content.addView(
            TextView(this).apply {
                textSize = 13f
                setTextColor(Color.rgb(120, 90, 20))
                setPadding(0, 16, 0, 16)
                text = "หมายเหตุ: DeepSeek API ยังไม่รองรับการอ่านภาพ — ใช้ OpenRouter หรือ Gemini " +
                    "หรือกรอก Base URL ของผู้ให้บริการที่รองรับรูปภาพ"
            },
        )

        // Wire the spinner only after every field exists, and only refill the fields when the
        // user actually picks a different preset (the initial callback must not wipe the saved
        // base URL / model).
        var lastPresetId = settings.presetId
        presetSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            AiPresets.all.map { it.label },
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        presetSpinner.setSelection(AiPresets.all.indexOfFirst { it.id == settings.presetId }.coerceAtLeast(0))
        presetSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: android.view.View?,
                position: Int,
                id: Long,
            ) {
                val preset = AiPresets.all.getOrNull(position) ?: return
                if (preset.id == lastPresetId) return
                lastPresetId = preset.id
                if (preset.baseUrl.isNotEmpty()) {
                    baseUrlField.setText(preset.baseUrl)
                    modelField.setText(preset.defaultModel)
                }
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(Button(this).apply {
            text = "บันทึก"
            setOnClickListener { save() }
        })
        row.addView(Button(this).apply {
            text = "ลบคีย์"
            setOnClickListener {
                app.keyStore.clear()
                keyField.setText("")
                keyStatus.text = "ยังไม่มีคีย์"
                Toast.makeText(this@SettingsActivity, "ลบคีย์แล้ว", Toast.LENGTH_SHORT).show()
            }
        })
        row.addView(Button(this).apply {
            text = "ปิด"
            setOnClickListener { finish() }
        })
        content.addView(
            row,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        setContentView(ScrollView(this).apply { addView(content) })
    }

    private fun save() {
        val preset: AiPreset = AiPresets.all[presetSpinner.selectedItemPosition.coerceIn(0, AiPresets.all.lastIndex)]
        val baseUrl = baseUrlField.text.toString().trim()
        val model = modelField.text.toString().trim()
        val offlineOnly = offlineSwitch.isChecked
        val consent = consentSwitch.isChecked

        if (!offlineOnly && !consent) {
            Toast.makeText(this, "ต้องยินยอมเรื่องการส่งภาพก่อนใช้ AI", Toast.LENGTH_SHORT).show()
            return
        }
        if (!offlineOnly && (baseUrl.isEmpty() || model.isEmpty())) {
            Toast.makeText(this, "ต้องกรอก Base URL และ Model", Toast.LENGTH_SHORT).show()
            return
        }
        val key = keyField.text.toString().trim()
        if (key.isNotEmpty()) app.keyStore.save(key)

        app.settingsStore.save(
            AiSettings(
                presetId = preset.id,
                baseUrl = baseUrl.ifEmpty { AiPresets.GEMINI.baseUrl },
                model = model.ifEmpty { AiPresets.GEMINI.defaultModel },
                offlineOnly = offlineOnly,
                consentGiven = consent,
                autoCaptureSeconds = if (autoCaptureSwitch.isChecked) 3 else 0,
            ),
        )
        Toast.makeText(this, "บันทึกแล้ว", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(Color.DKGRAY)
        setPadding(0, 20, 0, 6)
    }

    private fun field(value: String, inputType: Int): EditText = EditText(this).apply {
        this.inputType = inputType
        setText(value)
        setSingleLine(true)
    }
}
