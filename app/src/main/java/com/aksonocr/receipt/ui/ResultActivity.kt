package com.aksonocr.receipt.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.aksonocr.receipt.model.Receipt

class ResultActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val json = intent.getStringExtra(EXTRA_JSON) ?: ""
        val source = intent.getStringExtra(EXTRA_SOURCE) ?: Receipt.SOURCE_UNKNOWN
        val note = intent.getStringExtra(EXTRA_NOTE).orEmpty()
        val issues = intent.getStringArrayExtra(EXTRA_ISSUES) ?: emptyArray()
        val notes = intent.getStringArrayListExtra(EXTRA_NOTES) ?: arrayListOf()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        val header = TextView(this).apply {
            textSize = 18f
            text = when {
                issues.isEmpty() -> "อ่านใบเสร็จสำเร็จ (ที่มา: $source)"
                else -> "ต้องตรวจสอบ (ที่มา: $source)"
            }
            setTextColor(if (issues.isEmpty()) Color.rgb(20, 120, 60) else Color.rgb(180, 60, 20))
        }
        content.addView(header)
        if (note.isNotBlank()) {
            content.addView(textView("หมายเหตุ: $note", Color.DKGRAY, 14f))
        }
        if (issues.isNotEmpty()) {
            content.addView(textView("ปัญหา: ${issues.joinToString(", ")}", Color.rgb(180, 60, 20), 14f))
        }
        if (notes.isNotEmpty()) {
            content.addView(textView(notes.joinToString("\n"), Color.rgb(120, 90, 20), 13f))
        }
        val body = TextView(this).apply {
            text = json
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, 24, 0, 24)
        }
        content.addView(body)

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val copy = Button(this).apply {
            text = "คัดลอก JSON"
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("receipt", json))
                Toast.makeText(this@ResultActivity, "คัดลอกแล้ว", Toast.LENGTH_SHORT).show()
            }
        }
        val close = Button(this).apply {
            text = "ปิด"
            setOnClickListener { finish() }
        }
        buttons.addView(copy)
        buttons.addView(close)
        content.addView(
            buttons,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        val scroll = ScrollView(this).apply { addView(content) }
        setContentView(scroll)
    }

    private fun textView(value: String, color: Int, size: Float): TextView = TextView(this).apply {
        this.text = value
        setTextColor(color)
        textSize = size
        setPadding(0, 12, 0, 12)
    }

    companion object {
        const val EXTRA_JSON = "receipt_json"
        const val EXTRA_SOURCE = "receipt_source"
        const val EXTRA_NOTE = "receipt_note"
        const val EXTRA_ISSUES = "receipt_issues"
        const val EXTRA_NOTES = "receipt_notes"
    }
}
