package com.marketsniper

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    companion object {
        private const val REQUEST_SCREEN_CAPTURE = 4101
        private val BG = Color.rgb(13, 7, 10)
        private val SURFACE = Color.rgb(29, 13, 19)
        private val CARD = Color.rgb(39, 16, 25)
        private val BURGUNDY = Color.rgb(105, 13, 39)
        private val RED = Color.rgb(224, 35, 75)
        private val PALE = Color.rgb(255, 235, 239)
        private val MUTED = Color.rgb(177, 139, 151)
        private val LINE = Color.rgb(91, 43, 58)
    }

    private lateinit var currentPriceInput: EditText
    private lateinit var fieldPriceInput: EditText
    private lateinit var result: TextView
    private lateinit var captureStatus: TextView
    private lateinit var mainScrollView: ScrollView
    private lateinit var calculatorSection: View
    private val calibrationInputs = linkedMapOf<String, Pair<EditText, EditText>>()
    private var calibrationReceiverRegistered = false
    private val calibrationResultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val key = intent?.getStringExtra(ScreenCaptureOcrService.EXTRA_CALIBRATION_KEY) ?: return
            val x = intent.getIntExtra(ScreenCaptureOcrService.EXTRA_CALIBRATION_X, -1)
            val y = intent.getIntExtra(ScreenCaptureOcrService.EXTRA_CALIBRATION_Y, -1)
            if (x < 0 || y < 0) return
            getSharedPreferences("market_calibration", Context.MODE_PRIVATE).edit()
                .putInt(key + "_x", x).putInt(key + "_y", y).apply()
            calibrationInputs[key]?.let { pair ->
                pair.first.setText(x.toString())
                pair.second.setText(y.toString())
            }
            Toast.makeText(this@MainActivity, "Точка сохранена: X=$x, Y=$y", Toast.LENGTH_SHORT).show()
        }
    }
    private var waitingForOverlayPermission = false
    private var resultReceiverRegistered = false
    private val accessibilityResultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val message = intent?.getStringExtra(MarketSniperAccessibilityService.EXTRA_RESULT) ?: return
            captureStatus.text = "●  $message"
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep Android's status bar (time, signal and battery) visible.
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            fitsSystemWindows = true
        }
        page.addView(topBar(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(12), dp(8), dp(12), dp(5)) })

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(24))
        }

        content.addView(eyebrow("MARKETPLACE AUTOMATION"))
        content.addView(text("MARKET\nSNIPER", 34f, PALE, true).apply {
            letterSpacing = 0.025f
            setPadding(0, dp(5), 0, dp(4))
        })
        content.addView(text("Точность. Скорость. Контроль рынка.", 14f, MUTED).apply {
            setPadding(0, 0, 0, dp(20))
        })

        content.addView(heroCard(), params(bottom = 18))
        content.addView(quickStats(), params(bottom = 18))
        content.addView(sectionHeading("ПАНЕЛЬ УПРАВЛЕНИЯ", "01 / CONTROL"), params(bottom = 10))
        content.addView(statusCard(), params(bottom = 10))
        content.addView(actionCard(), params(bottom = 22))
        content.addView(sectionHeading("КАЛЬКУЛЯТОР ЗАЯВКИ", "02 / PRICE ENGINE"), params(bottom = 10))
        content.addView(calculatorCard(), params(bottom = 20))
        content.addView(sectionHeading("ИНФОРМАЦИЯ", "03 / SYSTEM"), params(bottom = 10))
        content.addView(infoCard())

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(content)
        }
        mainScrollView = scroll
        page.addView(mainScrollView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        page.addView(bottomNavigation(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(12), dp(5), dp(12), dp(8)) })
        setContentView(page)
        val calibrationFilter = IntentFilter(ScreenCaptureOcrService.ACTION_CALIBRATION_RESULT)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(calibrationResultReceiver, calibrationFilter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(calibrationResultReceiver, calibrationFilter)
        calibrationReceiverRegistered = true
    }

    private fun topBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(15), dp(20), dp(15))
        background = shape(SURFACE, LINE, 18)
        val mark = TextView(this@MainActivity).apply {
            text = "M."
            textSize = 23f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(RED)
        }
        addView(mark)
        val brand = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 0, 0, 0)
            addView(text("MARKET SNIPER", 13f, PALE, true))
            addView(text("STANDOFF 2  •  MARKET SNIPER", 9f, MUTED))
        }
        addView(brand, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(TextView(this@MainActivity).apply {
            text = "●  LIVE PANEL"
            textSize = 9f
            letterSpacing = 0.06f
            setTextColor(Color.rgb(255, 111, 139))
            background = shape(BURGUNDY, RED, 30)
            setPadding(10, 8, 10, 8)
        })
    }

    private fun heroCard(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(19), dp(18), dp(18))
        background = shape(
            intArrayOf(Color.rgb(78, 13, 34), Color.rgb(35, 12, 21)),
            RED, 18
        )
        addView(eyebrow("✦  AUTOMATIC MARKET SNIPER"))
        addView(text("MARKET\nSNIPER", 30f, PALE, true).apply {
            letterSpacing = 0.06f
            setPadding(0, 8, 0, 3)
        })
        addView(text("Охота за лучшей заявкой начинается здесь.", 13f, Color.rgb(245, 194, 207)).apply {
            setLineSpacing(3f, 1f)
        })
        addView(text("╱╲   ✦   ╱╲", 26f, Color.rgb(255, 116, 148), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(5))
        })
        addView(text("PRECISION  •  SPEED  •  CONTROL", 9f, Color.rgb(255, 169, 188), true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.12f
        })
        addView(styledButton("▶   ЗАПУСТИТЬ СКАНИРОВАНИЕ", true).apply {
            setOnClickListener { beginCaptureSetup() }
        }, params(top = 16))
        addView(text("STANDOFF 2  /  MARKET SNIPER", 9f, Color.rgb(235, 150, 171)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
    }

    private fun statusCard(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(15), dp(14), dp(15), dp(14))
        background = shape(CARD, LINE, 19)
        addView(eyebrow("SCREEN RECOGNITION"))
        captureStatus = text("●  ЗАХВАТ ЭКРАНА ВЫКЛЮЧЕН", 13f, Color.rgb(255, 126, 151), true).apply {
            setPadding(0, dp(8), 0, dp(2))
        }
        addView(captureStatus)
        addView(text("Разреши захват экрана и отображение поверх других окон.", 11f, MUTED))
    }

    private fun actionCard(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(15), dp(10), dp(15), dp(10))
        background = shape(SURFACE, LINE, 19)
        addView(styledButton("ОТКРЫТЬ НАСТРОЙКИ АВТОНАЖАТИЙ", false).apply {
            setOnClickListener { openAccessibilitySettings() }
        }, params(top = dp(5), bottom = dp(5)))
        addView(styledButton("ОСТАНОВИТЬ OCR И ПАНЕЛЬ", false).apply {
            setOnClickListener {
                stopService(Intent(this@MainActivity, ScreenCaptureOcrService::class.java))
                captureStatus.text = "●  ЗАХВАТ ЭКРАНА ОСТАНОВЛЕН"
                Toast.makeText(this@MainActivity, "Сканирование остановлено", Toast.LENGTH_SHORT).show()
            }
        }, params(top = dp(5), bottom = dp(10)))

        addView(text("КАЛИБРОВКА РЫНКА", 11f, RED, true), params(bottom = dp(4)))
        addView(text("Сначала открой рынок Standoff 2 и оставь нужную кнопку видимой. Нажми «ОТМЕТИТЬ», сразу вернись в игру. Через 4 секунды появится затемнение: коснись центра нужного элемента. Игра это касание НЕ получит — оно только запишет точку.", 10f, MUTED).apply {
            setLineSpacing(dp(2).toFloat(), 1f)
        }, params(bottom = dp(7)))

        addCalibrationPoint("Поле ввода цены", "price_field")
        addCalibrationPoint("Кнопка выставления заявки", "place_bid")
        addCalibrationPoint("Кнопка отмены заявки", "cancel_bid")

        addView(styledButton("3 · ПРОВЕРИТЬ, ЧТО ВСЕ 3 ТОЧКИ СОХРАНЕНЫ", true).apply {
            setOnClickListener { saveCalibration() }
        }, params(top = dp(8), bottom = dp(5)))
        addView(text("Пока это только калибровка и тест точек. Покупка и отмена автоматически не запускаются.", 10f, MUTED).apply {
            setLineSpacing(dp(2).toFloat(), 1f)
        }, params(bottom = dp(4)))
    }

    private fun LinearLayout.addCalibrationPoint(label: String, key: String) {
        val prefs = getSharedPreferences("market_calibration", Context.MODE_PRIVATE)
        val pair = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = shape(CARD, LINE, 12)
        }
        pair.addView(text(label, 11f, PALE, true), params(bottom = dp(5)))
        val fields = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val x = createInput("X").apply {
            val stored = prefs.getInt("${key}_x", -1)
            if (stored >= 0) setText(stored.toString())
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = false
        }
        val y = createInput("Y").apply {
            val stored = prefs.getInt("${key}_y", -1)
            if (stored >= 0) setText(stored.toString())
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = false
        }
        calibrationInputs[key] = x to y
        fields.addView(x, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        fields.addView(y, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        pair.addView(text("КООРДИНАТЫ ЭКРАНА · ПИКСЕЛИ", 9f, MUTED), params(bottom = dp(3)))
        pair.addView(fields)
        pair.addView(styledButton("1 · ОТМЕТИТЬ ЭТУ ТОЧКУ", true).apply {
            setOnClickListener { requestCoordinateCapture(key, label) }
        }, params(top = dp(5)))
        pair.addView(styledButton("2 · ПОКАЗАТЬ, ГДЕ ЭТА ТОЧКА", false).apply {
            setOnClickListener {
                val px = x.text.toString().toFloatOrNull()
                val py = y.text.toString().toFloatOrNull()
                if (px == null || py == null) {
                    Toast.makeText(this@MainActivity, "Сначала отметь точку на экране", Toast.LENGTH_SHORT).show()
                } else {
                    showCalibrationPoint(px, py, label)
                }
            }
        }, params(top = dp(4)))
        addView(pair, params(bottom = dp(7)))
    }

    private fun requestCoordinateCapture(key: String, label: String) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Разреши отображение поверх других окон", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
            return
        }
        val captureRunning = getSharedPreferences("market_runtime", Context.MODE_PRIVATE).getBoolean("capture_running", false)
        if (!captureRunning) {
            Toast.makeText(this, "Сначала запусти сканирование экрана", Toast.LENGTH_LONG).show()
            return
        }
        val serviceIntent = Intent(this, ScreenCaptureOcrService::class.java).apply {
            action = ScreenCaptureOcrService.ACTION_CALIBRATE_TOUCH
            putExtra(ScreenCaptureOcrService.EXTRA_CALIBRATION_KEY, key)
        }
        startService(serviceIntent)
        captureStatus.text = "●  ОЖИДАЮ КАСАНИЕ: " + label
    }
    private fun saveCalibration() {
        val editor = getSharedPreferences("market_calibration", Context.MODE_PRIVATE).edit()
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(metrics)
        for ((key, fields) in calibrationInputs) {
            val x = fields.first.text.toString().toIntOrNull()
            val y = fields.second.text.toString().toIntOrNull()
            if (x == null || y == null || x < 0 || y < 0 ||
                x >= metrics.widthPixels || y >= metrics.heightPixels) {
                Toast.makeText(this, "Проверь координаты для всех трёх точек", Toast.LENGTH_LONG).show()
                return
            }
            editor.putInt("${key}_x", x).putInt("${key}_y", y)
        }
        editor.apply()
        Toast.makeText(this, "Координаты калибровки сохранены", Toast.LENGTH_SHORT).show()
    }

    private fun showCalibrationPoint(x: Float, y: Float, label: String) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Разреши отображение поверх других окон", Toast.LENGTH_LONG).show()
            return
        }
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(metrics)
        if (x < 0f || y < 0f || x >= metrics.widthPixels || y >= metrics.heightPixels) {
            Toast.makeText(this, "Точка вне экрана — отметь её заново", Toast.LENGTH_LONG).show()
            return
        }
        val wm = getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
        val marker = TextView(this).apply {
            text = "●"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(RED)
                setStroke(dp(3), Color.WHITE)
            }
            elevation = dp(8).toFloat()
        }
        val markerSize = dp(48)
        val params = android.view.WindowManager.LayoutParams(
            markerSize, markerSize,
            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x.toInt() - markerSize / 2
            this.y = y.toInt() - markerSize / 2
        }
        try {
            wm.addView(marker, params)
            Toast.makeText(this, "Красная метка показывает сохранённую точку: $label. Нажатия в игре не будет.", Toast.LENGTH_LONG).show()
            Handler(Looper.getMainLooper()).postDelayed({
                try { wm.removeView(marker) } catch (_: Exception) { }
            }, 1_800L)
        } catch (error: Exception) {
            Toast.makeText(this, "Не удалось показать точку: ${error.localizedMessage ?: "ошибка"}", Toast.LENGTH_LONG).show()
        }
    }
    private fun calculatorCard(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(15), dp(15), dp(15), dp(15))
        background = shape(CARD, LINE, 19)
        addView(text("Рассчитай цену перебивания заявки", 15f, PALE, true))
        addView(text("Введи значения для проверки формулы вручную.", 11f, MUTED).apply {
            setPadding(0, dp(4), 0, dp(13))
        })
        currentPriceInput = createInput("Текущая цена заявки · 1.25")
        fieldPriceInput = createInput("Цена из поля ввода · 1.40")
        addView(currentPriceInput, params(bottom = 9))
        addView(fieldPriceInput, params(bottom = 10))
        addView(styledButton("РАССЧИТАТЬ ЦЕНУ", true).apply {
            setOnClickListener { calculate() }
        })
        result = text("Результат появится здесь", 14f, PALE, true).apply {
            setPadding(dp(13), dp(14), dp(13), dp(14))
            background = shape(SURFACE, BURGUNDY, 15)
        }
        addView(result, params(top = 10))
    }

    private fun infoCard(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(15, 14, 15, 14)
        background = shape(SURFACE, LINE, 19)
        addView(text("ТЕКУЩИЕ ВОЗМОЖНОСТИ", 11f, RED, true))
        addView(text("• OCR распознаёт текст на всём экране\n• Плавающую панель можно перемещать поверх игры\n• Ручной расчёт использует формулу MarketSniper", 12f, PALE).apply {
            setLineSpacing(5f, 1f)
            setPadding(0, dp(9), 0, dp(8))
        })
        addView(text("Координаты поля цены, выставления и отмены можно сохранить и проверить одиночными касаниями. Автоматические сделки пока выключены до подтверждения работы элементов на устройстве.", 11f, MUTED).apply {
            setLineSpacing(3f, 1f)
        })
    }


    private fun quickStats(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        val items = listOf("▤" to "OCR\nСКАНЕР", "▶" to "АВТО\nНАЖАТИЯ", "₽" to "ЦЕНА\nЗАЯВКИ")
        items.forEachIndexed { index, item ->
            val tile = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(7), dp(12), dp(7), dp(12))
                background = shape(CARD, LINE, 17)
                addView(text(item.first, 21f, RED, true).apply { gravity = Gravity.CENTER })
                addView(text(item.second, 9f, PALE, true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(0, dp(6), 0, 0)
                })
                setOnClickListener {
                    when (index) {
                        0 -> beginCaptureSetup()
                        1 -> Toast.makeText(this@MainActivity, "Автонажатие пока не подключено. Настройки Android повторно открывать не нужно.", Toast.LENGTH_LONG).show()
                        2 -> {
                            Toast.makeText(this@MainActivity, "Калькулятор заявки ниже", Toast.LENGTH_SHORT).show()
                            if (::mainScrollView.isInitialized && ::calculatorSection.isInitialized) {
                                mainScrollView.post {
                                    mainScrollView.smoothScrollTo(0, (calculatorSection.top - dp(48)).coerceAtLeast(0))
                                }
                            }
                        }
                    }
                }
            }
            addView(tile, LinearLayout.LayoutParams(0, dp(76), 1f).apply {
                if (index > 0) leftMargin = dp(8)
            })
        }
    }

    private fun bottomNavigation(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(11), dp(8), dp(11))
        background = shape(SURFACE, LINE, 18)
        val tabs = listOf("⌂" to "ГЛАВНАЯ", "▤" to "СКАНЕР", "▶" to "АВТО", "⚙" to "НАСТРОЙКИ")
        tabs.forEachIndexed { index, tab ->
            val item = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(3), dp(7), dp(3), dp(7))
                minimumHeight = dp(62)
                addView(text(tab.first, 20f, if (index == 0) RED else MUTED, true).apply {
                    gravity = Gravity.CENTER
                })
                addView(text(tab.second, 8f, if (index == 0) PALE else MUTED, true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setLineSpacing(dp(1).toFloat(), 1f)
                    setPadding(0, dp(4), 0, 0)
                })
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    when (index) {
                        0 -> { /* Already on the home screen. */ }
                        1 -> beginCaptureSetup()
                        2 -> Toast.makeText(this@MainActivity, "Автонажатие пока не подключено. Панель распознаёт экран, но пока не нажимает кнопки рынка.", Toast.LENGTH_LONG).show()
                        3 -> openAppSettings()
                    }
                }
            }
            addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun sectionHeading(title: String, index: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(text(title, 12f, PALE, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(text(index, 9f, MUTED))
    }

    private fun eyebrow(value: String) = text(value, 9f, Color.rgb(255, 130, 155), true).apply {
        letterSpacing = 0.13f
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            includeFontPadding = false
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun styledButton(label: String, primary: Boolean) = Button(this).apply {
        text = label
        textSize = 11f
        isAllCaps = false
        gravity = Gravity.CENTER
        maxLines = 2
        setLineSpacing(dp(2).toFloat(), 1f)
        includeFontPadding = false
        minWidth = 0
        letterSpacing = 0.015f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(PALE)
        background = shape(if (primary) BURGUNDY else SURFACE, if (primary) RED else LINE, 14)
        minHeight = dp(56)
        setPadding(dp(14), dp(11), dp(14), dp(11))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun shape(fill: Int, stroke: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun shape(colors: IntArray, stroke: Int, radius: Int) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, colors
    ).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun params(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, top, 0, bottom)
        }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось открыть настройки специальных возможностей", Toast.LENGTH_LONG).show()
        }
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось открыть настройки приложения", Toast.LENGTH_LONG).show()
        }
    }

    private fun beginCaptureSetup() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            waitingForOverlayPermission = true
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        requestScreenCapture()
    }

    override fun onResume() {
        super.onResume()
        if (!resultReceiverRegistered) {
            val filter = IntentFilter(MarketSniperAccessibilityService.ACTION_RESULT)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(accessibilityResultReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(accessibilityResultReceiver, filter)
            resultReceiverRegistered = true
        }
        if (waitingForOverlayPermission) {
            waitingForOverlayPermission = false
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) {
                requestScreenCapture()
            } else {
                captureStatus.text = "●  РАЗРЕШЕНИЕ НА ПАНЕЛЬ НЕ ВЫДАНО"
            }
        }
    }

    override fun onDestroy() {
        if (calibrationReceiverRegistered) {
            unregisterReceiver(calibrationResultReceiver)
            calibrationReceiverRegistered = false
        }
        super.onDestroy()
    }
    override fun onPause() {
        if (resultReceiverRegistered) {
            unregisterReceiver(accessibilityResultReceiver)
            resultReceiverRegistered = false
        }
        super.onPause()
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
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent) else startService(serviceIntent)
        captureStatus.text = "●  OCR ЗАПУЩЕН — ПАНЕЛЬ ПОВЕРХ ИГРЫ"
    }

    private fun createInput(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        textSize = 13f
        setHintTextColor(MUTED)
        setTextColor(PALE)
        background = shape(SURFACE, LINE, 10)
        setPadding(dp(14), dp(9), dp(14), dp(9))
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or
            android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
            android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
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
