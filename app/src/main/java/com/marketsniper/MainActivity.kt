package com.marketsniper

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    companion object {
        private const val REQUEST_SCREEN_CAPTURE = 4101
        private val BG = Color.rgb(18, 5, 10)
        private val PANEL = Color.rgb(39, 10, 20)
        private val BURGUNDY = Color.rgb(112, 12, 39)
        private val RED = Color.rgb(226, 31, 65)
        private val PALE = Color.rgb(255, 224, 230)
        private val MUTED = Color.rgb(190, 145, 157)
    }

    private lateinit var currentPriceInput: EditText
    private lateinit var fieldPriceInput: EditText
    private lateinit var result: TextView
    private lateinit var captureStatus: TextView
    private var waitingForOverlayPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 38, 28, 28)
            setBackgroundColor(BG)
        }

        val title = TextView(this).apply {
            text = "MARKET SNIPER"
            textSize = 27f
            letterSpacing = 0.12f
            setTextColor(RED)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

        val subtitle = TextView(this).apply {
            text = "PRECISION • MARKET CONTROL"
            textSize = 11f
            letterSpacing = 0.16f
            setTextColor(MUTED)
            setPadding(0, 3, 0, 22)
        }

        captureStatus = TextView(this).apply {
            text = "●  ЗАХВАТ ЭКРАНА ВЫКЛЮЧЕН"
            textSize = 13f
            setTextColor(Color.rgb(255, 100, 125))
            setPadding(14, 14, 14, 14)
            background = rounded(PANEL, RED, 12)
        }

        val startCaptureButton = styledButton("ЗАПУСТИТЬ OCR И ПЛАВАЮЩУЮ ПАНЕЛЬ", true).apply {
            setOnClickListener { beginCaptureSetup() }
        }

        val accessibilityButton = styledButton("НАСТРОИТЬ СЛУЖБУ АВТОНАЖАТИЙ", false).apply {
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }

        val stopCaptureButton = styledButton("ОСТАНОВИТЬ ЗАХВАТ", false).apply {
            setOnClickListener {
                stopService(Intent(this@MainActivity, ScreenCaptureOcrService::class.java))
                captureStatus.text = "●  ЗАХВАТ ЭКРАНА ОСТАНОВЛЕН"
            }
        }

        currentPriceInput = createInput("Текущая цена заявки, например 1.25")
        fieldPriceInput = createInput("Цена из поля ввода, например 1.40")

        val calculateButton = styledButton("РАССЧИТАТЬ ЦЕНУ ПЕРЕБИВАНИЯ", true).apply {
            setOnClickListener { calculate() }
        }

        result = TextView(this).apply {
            textSize = 17f
            setTextColor(PALE)
            setPadding(14, 14, 14, 14)
            background = rounded(PANEL, BURGUNDY, 12)
        }

        val note = TextView(this).apply {
            text = "Плавающая панель работает поверх игры. OCR пока анализирует весь экран. Автоматический перебив будет подключён после калибровки областей и проверки координат."
            textSize = 12f
            setLineSpacing(3f, 1f)
            setTextColor(MUTED)
            setPadding(4, 18, 4, 8)
        }

        layout.addView(title)
        layout.addView(subtitle)
        layout.addView(captureStatus, spacedParams(bottom = 14))
        layout.addView(startCaptureButton, spacedParams(top = 14, bottom = 8))
        layout.addView(accessibilityButton, spacedParams(bottom = 8))
        layout.addView(stopCaptureButton, spacedParams(bottom = 22))
        layout.addView(sectionLabel("РУЧНОЙ РАСЧЁТ"))
        layout.addView(currentPriceInput, spacedParams(bottom = 8))
        layout.addView(fieldPriceInput, spacedParams(bottom = 10))
        layout.addView(calculateButton, spacedParams(bottom = 10))
        layout.addView(result, spacedParams(bottom = 8))
        layout.addView(note)

        setContentView(layout)
    }

    private fun sectionLabel(value: String) = TextView(this).apply {
        text = value
        textSize = 12f
        letterSpacing = 0.12f
        setTextColor(RED)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        setPadding(2, 0, 0, 10)
    }

    private fun styledButton(label: String, primary: Boolean) = Button(this).apply {
        text = label
        textSize = 12f
        isAllCaps = false
        letterSpacing = 0.04f
        setTextColor(Color.WHITE)
        background = rounded(if (primary) BURGUNDY else PANEL, if (primary) RED else Color.rgb(93, 35, 52), 12)
        minHeight = 50
        setPadding(14, 8, 14, 8)
    }

    private fun rounded(fill: Int, stroke: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radius.toFloat()
        setStroke(1, stroke)
    }

    private fun spacedParams(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, top, 0, bottom)
        }

    private fun beginCaptureSetup() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            waitingForOverlayPermission = true
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return
        }
        requestScreenCapture()
    }

    override fun onResume() {
        super.onResume()
        if (waitingForOverlayPermission) {
            waitingForOverlayPermission = false
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) {
                requestScreenCapture()
            } else {
                captureStatus.text = "●  РАЗРЕШЕНИЕ НА ПАНЕЛЬ НЕ ВЫДАНО"
            }
        }
    }

    private fun requestScreenCapture() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_SCREEN_CAPTURE)
    }

    @Deprecated("Deprecated by Android; retained for compatibility with the min SDK")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SCREEN_CAPTURE) return

        if (resultCode != RESULT_OK || data == null) {
            captureStatus.text = "●  РАЗРЕШЕНИЕ НА ЗАХВАТ НЕ ВЫДАНО"
            return
        }

        val serviceIntent = Intent(this, ScreenCaptureOcrService::class.java).apply {
            putExtra(ScreenCaptureOcrService.EXTRA_RESULT_CODE, resultCode)
            putExtra(ScreenCaptureOcrService.EXTRA_RESULT_DATA, data)
        }

        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
        captureStatus.text = "●  OCR ЗАПУЩЕН — ПАНЕЛЬ ПОВЕРХ ИГРЫ"
    }

    private fun createInput(hintText: String): EditText =
        EditText(this).apply {
            hint = hintText
            textSize = 14f
            setHintTextColor(MUTED)
            setTextColor(PALE)
            background = rounded(PANEL, Color.rgb(93, 35, 52), 12)
            setPadding(16, 10, 16, 10)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
                android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

    private fun calculate() {
        val current = MarketSniperEngine.parsePriceCents(currentPriceInput.text.toString())
        val field = MarketSniperEngine.parsePriceCents(fieldPriceInput.text.toString())

        if (current == null || field == null) {
            result.text = "Введи обе цены в формате 1.25"
            return
        }

        val counter = MarketSniperEngine.calculateCounterPriceCents(current, field)
        result.text = if (counter == null) {
            "Цена из поля должна быть больше 0.03"
        } else {
            "ЦЕНА ПЕРЕБИВАНИЯ: ${MarketSniperEngine.formatPrice(counter)}"
        }
    }
}
