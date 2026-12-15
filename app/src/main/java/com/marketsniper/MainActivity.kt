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
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    companion object {
        private const val REQUEST_SCREEN_CAPTURE = 4101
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
            setPadding(32, 48, 32, 32)
            setBackgroundColor(Color.rgb(20, 20, 28))
        }

        val title = TextView(this).apply {
            text = "MARKET SNIPER"
            textSize = 26f
            setTextColor(Color.WHITE)
        }

        captureStatus = TextView(this).apply {
            text = "Захват экрана выключен"
            textSize = 16f
            setTextColor(Color.GREEN)
        }

        val startCaptureButton = Button(this).apply {
            text = "ЗАПУСТИТЬ OCR И ПЛАВАЮЩУЮ ПАНЕЛЬ"
            setOnClickListener { beginCaptureSetup() }
        }

        val accessibilityButton = Button(this).apply {
            text = "ВКЛЮЧИТЬ СЛУЖБУ АВТОНАЖАТИЙ"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }

        val stopCaptureButton = Button(this).apply {
            text = "ОСТАНОВИТЬ ЗАХВАТ"
            setOnClickListener {
                stopService(Intent(this@MainActivity, ScreenCaptureOcrService::class.java))
                captureStatus.text = "Захват экрана остановлен"
            }
        }

        currentPriceInput = createInput("Текущая цена заявки, например 1.25")
        fieldPriceInput = createInput("Цена из поля ввода, например 1.40")

        val calculateButton = Button(this).apply {
            text = "ПРОВЕРИТЬ РАСЧЁТ"
            setOnClickListener { calculate() }
        }

        result = TextView(this).apply {
            textSize = 17f
            setTextColor(Color.WHITE)
        }

        val note = TextView(this).apply {
            text = "Плавающая панель работает поверх игры. OCR пока анализирует весь экран. Служба автонажатий добавлена, но автоматический перебив будет включён только после калибровки областей и проверки координат."
            textSize = 14f
            setTextColor(Color.LTGRAY)
        }

        layout.addView(title)
        layout.addView(captureStatus)
        layout.addView(startCaptureButton)
        layout.addView(accessibilityButton)\n        layout.addView(stopCaptureButton)
        layout.addView(currentPriceInput)
        layout.addView(fieldPriceInput)
        layout.addView(calculateButton)
        layout.addView(result)
        layout.addView(note)

        setContentView(layout)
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
                captureStatus.text = "Разрешение на плавающую панель не выдано"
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
            captureStatus.text = "Разрешение на захват экрана не выдано"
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
        captureStatus.text = "OCR запущен — панель появится поверх игры"
    }

    private fun createInput(hintText: String): EditText =
        EditText(this).apply {
            hint = hintText
            setHintTextColor(Color.LTGRAY)
            setTextColor(Color.WHITE)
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
            "Цена перебивания: ${MarketSniperEngine.formatPrice(counter)}"
        }
    }
}
