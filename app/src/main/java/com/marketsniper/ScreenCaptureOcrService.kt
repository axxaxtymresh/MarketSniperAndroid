package com.marketsniper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.content.ComponentName
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.ViewGroup
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean

class ScreenCaptureOcrService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        const val ACTION_STATUS = "com.marketsniper.OCR_STATUS"
        const val EXTRA_STATUS_TEXT = "status_text"
        const val ACTION_CALIBRATE_TOUCH = "com.marketsniper.CALIBRATE_TOUCH"
        const val ACTION_CALIBRATION_RESULT = "com.marketsniper.CALIBRATION_RESULT"
        const val EXTRA_CALIBRATION_KEY = "calibration_key"
        const val EXTRA_CALIBRATION_X = "calibration_x"
        const val EXTRA_CALIBRATION_Y = "calibration_y"

        private const val CHANNEL_ID = "marketsniper_capture"
        private const val NOTIFICATION_ID = 4102
        private const val OCR_INTERVAL_MS = 700L
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var workerThread: HandlerThread? = null
    private var worker: Handler? = null
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val processing = AtomicBoolean(false)
    private var lastOcrAt = 0L
    private var screenWidth = 0
    private var screenHeight = 0
    private var screenDensity = 0
    private var previousBuyRequestCents: Long? = null
    private var lastLowestSellLotCents: Long? = null
    private var lastSellLotSeenAt = 0L
    private var lastSignalKey: String? = null

    private lateinit var windowManager: WindowManager
    private var overlayRoot: LinearLayout? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var overlayStatus: TextView? = null
    private var overlayDetails: View? = null
    private var overlayCalibrationStatus: TextView? = null
    private var collapsed = false
    private var calibrationOverlay: View? = null
    private val calibrationHandler = Handler(Looper.getMainLooper())
    private var accessibilityStatusRegistered = false
    private val accessibilityStatusReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != MarketSniperAccessibilityService.ACTION_TREE_STATUS) return
            val message = intent.getStringExtra(MarketSniperAccessibilityService.EXTRA_TREE_STATUS).orEmpty()
            overlayCalibrationStatus?.post { overlayCalibrationStatus?.text = message }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CALIBRATE_TOUCH) {
            val key = intent.getStringExtra(EXTRA_CALIBRATION_KEY).orEmpty()
            if (!::windowManager.isInitialized || key !in setOf("price_field", "place_bid", "cancel_bid")) {
                sendCalibrationStatus("Сначала запусти сканирование экрана")
            } else {
                sendCalibrationStatus("Переключись в Standoff 2 — через 4 секунды появится режим отметки")
                calibrationHandler.postDelayed({ showCalibrationCapture(key) }, 4_000L)
            }
            return START_NOT_STICKY
        }
        createNotificationChannel()
        startAsForeground()

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode == 0 || data == null) {
            updateStatus("Нет разрешения на захват экрана")
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            startCapture(resultCode, data)
        } catch (error: Exception) {
            updateStatus("Ошибка запуска: ${error.message ?: "unknown"}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val notification = buildNotification("Запуск OCR")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        getSharedPreferences("market_runtime", MODE_PRIVATE).edit().putBoolean("capture_running", true).apply()
        if (!accessibilityStatusRegistered) {
            val filter = android.content.IntentFilter(MarketSniperAccessibilityService.ACTION_TREE_STATUS)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(accessibilityStatusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(accessibilityStatusReceiver, filter)
            accessibilityStatusRegistered = true
        }
        createOverlay()

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = manager.getMediaProjection(resultCode, data)

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        screenDensity = metrics.densityDpi

        workerThread = HandlerThread("MarketSniperOCR").also { it.start() }
        worker = Handler(workerThread!!.looper)
        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)

        imageReader!!.setOnImageAvailableListener({ reader ->
            val now = SystemClock.elapsedRealtime()
            if (now - lastOcrAt < OCR_INTERVAL_MS || !processing.compareAndSet(false, true)) {
                reader.acquireLatestImage()?.close()
                return@setOnImageAvailableListener
            }
            val image = reader.acquireLatestImage()
            if (image == null) {
                processing.set(false)
                return@setOnImageAvailableListener
            }
            lastOcrAt = now
            val bitmap = try { imageToBitmap(image) } catch (_: Exception) { null } finally { image.close() }
            if (bitmap == null) processing.set(false) else runOcr(bitmap)
        }, worker)

        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                updateStatus("Захват экрана остановлен")
                stopSelf()
            }
        }, worker)

        virtualDisplay = projection?.createVirtualDisplay(
            "MarketSniperScreen", screenWidth, screenHeight, screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader!!.surface, null, worker
        )
        updateStatus("Панель активна • OCR запущен")
    }

    private fun createOverlay() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        fun panelText(value: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
        fun panelButton(label: String, fill: Int, stroke: Int, action: () -> Unit) =
            Button(this).apply {
                text = label
                textSize = 10f
                isAllCaps = false
                setTextColor(Color.WHITE)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply {
                    setColor(fill)
                    cornerRadius = dp(11).toFloat()
                    setStroke(dp(1), stroke)
                }
                minHeight = dp(38)
                setPadding(dp(10), 0, dp(10), 0)
                setOnClickListener { action() }
            }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(11), dp(13), dp(11))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(65, 8, 27), Color.rgb(19, 7, 13))
            ).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(2), Color.rgb(190, 25, 65))
            }
            elevation = dp(12).toFloat()
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        brand.addView(panelText("✦ MARKET SNIPER", 13f, Color.rgb(255, 75, 111), true))
        brand.addView(panelText("STANDOFF 2  •  MARKET SNIPER", 8f, Color.rgb(203, 151, 166)))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))

        val live = panelText("● LIVE", 9f, Color.rgb(255, 190, 205), true).apply {
            background = GradientDrawable().apply {
                setColor(Color.rgb(104, 13, 43))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.rgb(213, 43, 82))
            }
            setPadding(dp(9), dp(6), dp(9), dp(6))
        }
        header.addView(live)
        val collapseButton = panelButton("−", Color.rgb(75, 13, 33), Color.rgb(130, 37, 61)) {
            toggleCollapsed()
        }.apply { minWidth = dp(38) }
        header.addView(collapseButton, LinearLayout.LayoutParams(dp(42), dp(38)).apply {
            leftMargin = dp(7)
        })
        val stopButton = panelButton("STOP", Color.rgb(174, 13, 48), Color.rgb(239, 58, 91)) {
            stopSelf()
        }
        header.addView(stopButton, LinearLayout.LayoutParams(dp(62), dp(38)).apply {
            leftMargin = dp(6)
        })

        val separator = View(this).apply {
            setBackgroundColor(Color.rgb(112, 37, 58))
        }
        val statusBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), dp(9), dp(11), dp(9))
            background = GradientDrawable().apply {
                setColor(Color.rgb(34, 10, 19))
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), Color.rgb(91, 32, 52))
            }
        }
        statusBox.addView(panelText("РАСПОЗНАВАНИЕ ЭКРАНА", 8f, Color.rgb(220, 135, 157), true))
        overlayStatus = panelText("Подключение OCR…", 12f, Color.rgb(255, 232, 238), true).apply {
            maxLines = 7
            setPadding(0, dp(5), 0, 0)
        }
        statusBox.addView(overlayStatus)
        val calibrationTitle = panelText("АВТОМАТИЧЕСКИЙ ПЕРЕХВАТ", 9f, Color.rgb(255, 190, 205), true)
        val calibrationHint = panelText("Ищем поле цены и кнопки через Android. Координаты не используются.", 9f, Color.rgb(220, 180, 192)).apply { setPadding(0, dp(4), 0, dp(7)) }
        overlayCalibrationStatus = panelText("Ожидаю данные специальных возможностей…", 9f, Color.rgb(255, 222, 231)).apply { setPadding(0, dp(7), 0, 0); maxLines = 7 }
        lateinit var autoToggle: Button
        autoToggle = panelButton("ВКЛЮЧИТЬ АВТОПЕРЕХВАТ", Color.rgb(91, 13, 39), Color.rgb(181, 39, 78)) {
            val prefs = getSharedPreferences("market_runtime", MODE_PRIVATE)
            if (!isAccessibilityAutomationEnabled()) {
                prefs.edit().putBoolean("auto_enabled", false).apply()
                overlayCalibrationStatus?.text = "СЛУЖБА НЕ ВКЛЮЧЕНА. Открой настройки Android → Специальные возможности → Market Sniper и включи службу. Затем вернись в игру."
            } else {
                val enabled = !prefs.getBoolean("auto_enabled", false)
                prefs.edit().putBoolean("auto_enabled", enabled).apply()
                autoToggle.text = if (enabled) "ВЫКЛЮЧИТЬ АВТОПЕРЕХВАТ" else "ВКЛЮЧИТЬ АВТОПЕРЕХВАТ"
                overlayCalibrationStatus?.text = if (enabled) {
                    "АВТОПЕРЕХВАТ ВКЛЮЧЁН. Открой рынок Standoff 2. Жду ценовой сигнал OCR."
                } else {
                    "Автоперехват выключен."
                }
                if (enabled) sendBroadcast(Intent(MarketSniperAccessibilityService.ACTION_SCAN).setPackage(packageName))
            }
        }
        val automationNotice = panelText("Автоввод сработает только при однозначно найденном поле и кнопке. Не включай, если открыт не рынок.", 8f, Color.rgb(255, 190, 115), true).apply { setPadding(0, dp(7), 0, 0) }
        val footer = panelText("OCR SCANNER     ◆     MARKET MONITOR", 8f, Color.rgb(193, 128, 148), true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.06f
        }
        val sizeControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val narrower = panelButton("УЖЕ", Color.rgb(75, 13, 33), Color.rgb(130, 37, 61)) {
            overlayParams?.let { params ->
                params.width = (params.width - dp(28)).coerceAtLeast(dp(220))
                windowManager.updateViewLayout(panel, params)
            }
        }
        val wider = panelButton("ШИРЕ", Color.rgb(75, 13, 33), Color.rgb(130, 37, 61)) {
            overlayParams?.let { params ->
                params.width = (params.width + dp(28)).coerceAtMost(screenWidth - dp(24))
                windowManager.updateViewLayout(panel, params)
            }
        }
        val resetSize = panelButton("СБРОС", Color.rgb(75, 13, 33), Color.rgb(130, 37, 61)) {
            overlayParams?.let { params ->
                params.width = dp(330).coerceAtMost(screenWidth - dp(24))
                params.height = WindowManager.LayoutParams.WRAP_CONTENT
                windowManager.updateViewLayout(panel, params)
            }
        }
        sizeControls.addView(narrower, LinearLayout.LayoutParams(0, dp(34), 1f).apply { rightMargin = dp(5) })
        sizeControls.addView(wider, LinearLayout.LayoutParams(0, dp(34), 1f).apply { rightMargin = dp(5) })
        sizeControls.addView(resetSize, LinearLayout.LayoutParams(0, dp(34), 1f))
        val resizeGrip = panelText("↘ РАЗМЕР", 9f, Color.rgb(255, 190, 205), true).apply {
            gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(7), dp(3), dp(2))
            setOnTouchListener(object : View.OnTouchListener {
                private var startX = 0f
                private var startY = 0f
                private var startWidth = 0
                private var startHeight = 0
                override fun onTouch(view: View, event: MotionEvent): Boolean {
                    val params = overlayParams ?: return false
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            startX = event.rawX
                            startY = event.rawY
                            startWidth = params.width
                            startHeight = if (params.height > 0) params.height else panel.height
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            params.width = (startWidth + (event.rawX - startX).toInt())
                                .coerceIn(dp(220), screenWidth - dp(24))
                            params.height = (startHeight + (event.rawY - startY).toInt())
                                .coerceIn(dp(115), screenHeight - dp(150))
                            windowManager.updateViewLayout(panel, params)
                            return true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
                    }
                    return true
                }
            })
        }
        val resizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(sizeControls, LinearLayout.LayoutParams(0, -2, 1f))
            addView(resizeGrip, LinearLayout.LayoutParams(-2, dp(34)))
        }

        panel.addView(header)
        panel.addView(separator, LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(10)
            bottomMargin = dp(9)
        })
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(statusBox)
            addView(calibrationTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            addView(calibrationHint)
            addView(autoToggle, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(6) })
            addView(overlayCalibrationStatus)
            addView(automationNotice)
            addView(footer, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(9)
            })
        }
        overlayDetails = details
        panel.addView(details)
        panel.addView(resizeRow, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(7)
        })

        val params = WindowManager.LayoutParams(
            dp(330),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(100)
        }



        brand.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0f
            private var touchY = 0f
            override fun onTouch(view: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = startX + (event.rawX - touchX).toInt()
                        params.y = startY + (event.rawY - touchY).toInt()
                        windowManager.updateViewLayout(panel, params)
                        return true
                    }
                }
                return false
            }
        })

        overlayRoot = panel
        overlayParams = params
        windowManager.addView(panel, params)
    }

    private fun requestPanelCalibration(key: String) {
        if (key !in setOf("price_field", "place_bid", "cancel_bid")) return
        updateStatus("Через 4 секунды отметь: " + when (key) {
            "price_field" -> "центр поля цены"
            "place_bid" -> "центр кнопки выставления"
            else -> "центр кнопки отмены"
        })
        calibrationHandler.postDelayed({ showCalibrationCapture(key) }, 4_000L)
    }

    private fun refreshPanelCalibrationStatus() {
        val prefs = getSharedPreferences("market_calibration", MODE_PRIVATE)
        fun point(key: String, label: String): String {
            if (!prefs.contains(key + "_x") || !prefs.contains(key + "_y")) return "$label: не отмечено"
            return "$label: ${prefs.getInt(key + "_x", 0)}, ${prefs.getInt(key + "_y", 0)} px"
        }
        overlayCalibrationStatus?.text = listOf(point("price_field", "Цена"), point("place_bid", "Выставить"), point("cancel_bid", "Отменить")).joinToString("\n")
    }

    private fun toggleCollapsed() {
        val panel = overlayRoot ?: return
        collapsed = !collapsed
        overlayDetails?.visibility = if (collapsed) View.GONE else View.VISIBLE
        val header = panel.getChildAt(0) as? LinearLayout
        (header?.getChildAt(2) as? Button)?.text = if (collapsed) "+" else "−"
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        val buffer = plane.buffer
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        // createBitmap can return the source when no crop is needed.
        // Keep that bitmap alive for ML Kit instead of recycling it here.
        if (paddedWidth == image.width) return padded
        return try {
            Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        } finally {
            padded.recycle()
        }
    }

    private fun prepareOcrBitmap(source: Bitmap): Bitmap {
        val width = (source.width * 1.25f).toInt().coerceAtLeast(source.width)
        val height = (source.height * 1.25f).toInt().coerceAtLeast(source.height)
        val scaled = Bitmap.createScaledBitmap(source, width, height, true)
        if (scaled !== source && !source.isRecycled) source.recycle()
        val enhanced = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
        val contrast = 1.22f
        val offset = -24f
        val matrix = android.graphics.ColorMatrix(floatArrayOf(
            contrast, 0f, 0f, 0f, offset,
            0f, contrast, 0f, 0f, offset,
            0f, 0f, contrast, 0f, offset,
            0f, 0f, 0f, 1f, 0f
        ))
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(matrix)
        }
        android.graphics.Canvas(enhanced).drawBitmap(scaled, 0f, 0f, paint)
        if (!scaled.isRecycled) scaled.recycle()
        return enhanced
    }

    private fun runOcr(bitmap: Bitmap) {
        var ocrBitmap: Bitmap? = null
        try {
            ocrBitmap = prepareOcrBitmap(bitmap)
            recognizer.process(InputImage.fromBitmap(ocrBitmap, 0))
                .addOnSuccessListener { result ->
                    val allText = result.text
                    val positionedLines = result.textBlocks.flatMap { it.lines }
                        .mapNotNull { line ->
                            val bounds = line.boundingBox ?: return@mapNotNull null
                            MarketSniperOcrParser.PositionedLine(
                                line.text, bounds.left, bounds.top, bounds.right, bounds.bottom
                            )
                        }
                        .sortedWith(compareBy({ it.top }, { it.left }))
                    val observations = MarketSniperOcrParser.parsePositionedLines(positionedLines)
                    // The strongest visible buy request and cheapest sell lot define the spread.
                    val buy = observations.filter { it.role == MarketSniperOcrParser.Role.BUY_REQUEST }
                        .maxByOrNull { it.cents }
                    val sell = observations.filter { it.role == MarketSniperOcrParser.Role.SELL_LOT }
                        .minByOrNull { it.cents }
                    val buyCents = buy?.cents
                    val now = SystemClock.elapsedRealtime()
                    if (sell != null) {
                        lastLowestSellLotCents = sell.cents
                        lastSellLotSeenAt = now
                    }
                    val sellCents = sell?.cents ?: lastLowestSellLotCents
                        ?.takeIf { now - lastSellLotSeenAt <= 1_500L }
                    val candidate = if (buyCents != null && sellCents != null) {
                        MarketSniperEngine.calculateSnipingBidCents(
                            previousBuyRequestCents, buyCents, sellCents, minJumpCents = 2L
                        )
                    } else null
                    val signalKey = if (candidate != null) "$buyCents:$sellCents:$candidate" else null
                    val message = when {
                        candidate != null -> buildString {
                            append("ВОЗМОЖНОЕ ОКНО ПЕРЕХВАТА")
                            append("\nЗапрос: ${MarketSniperEngine.formatPrice(buyCents!!)}")
                            append("\nЛот: ${MarketSniperEngine.formatPrice(sellCents!!)}")
                            append("\nРасчёт ставки: ${MarketSniperEngine.formatPrice(candidate)}")
                            append(if (getSharedPreferences("market_runtime", MODE_PRIVATE).getBoolean("auto_enabled", false))
                                "\nАвтоперехват включён • передаю сигнал службе"
                            else "\nСигнал найден • автоперехват выключен")
                        }
                        observations.isNotEmpty() -> buildString {
                            append("РАСПОЗНАНО ЦЕН: ${observations.size}")
                            observations.distinctBy { it.cents }.take(6).forEach { item ->
                                append("\n")
                                val tag = when (item.role) {
                                    MarketSniperOcrParser.Role.BUY_REQUEST -> "ЗАПРОС"
                                    MarketSniperOcrParser.Role.SELL_LOT -> "ЛОТ"
                                    MarketSniperOcrParser.Role.OTHER -> "ЦЕНА"
                                }
                                append("$tag  ${MarketSniperEngine.formatPrice(item.cents)}")
                            }
                            if (buy == null || sell == null) append("\nНе удалось уверенно определить тип цены")
                        }
                        allText.isNotBlank() -> "ТЕКСТ НАЙДЕН, ЦЕНЫ НЕ ВЫДЕЛЕНЫ\n" + allText.replace("\n", " • ").take(180)
                        else -> "Экран захвачен • текст не найден"
                    }
                    if (signalKey != null && signalKey != lastSignalKey) {
                        lastSignalKey = signalKey
                        if (getSharedPreferences("market_runtime", MODE_PRIVATE).getBoolean("auto_enabled", false)) {
                            sendBroadcast(Intent(MarketSniperAccessibilityService.ACTION_SNIPE_CANDIDATE)
                                .setPackage(packageName)
                                .putExtra(MarketSniperAccessibilityService.EXTRA_BID_CENTS, candidate ?: 0L))
                        }
                        updateStatus(message)
                    } else if (signalKey == null) {
                        lastSignalKey = null
                        updateStatus(message)
                    }
                    if (buyCents != null) previousBuyRequestCents = buyCents
                }
                .addOnFailureListener { error ->
                    updateStatus("Ошибка OCR: ${error.localizedMessage ?: "unknown"}")
                }
                .addOnCompleteListener {
                    ocrBitmap?.let { if (!it.isRecycled) it.recycle() }
                    processing.set(false)
                }
        } catch (error: Exception) {
            ocrBitmap?.let { if (!it.isRecycled) it.recycle() }
            if (!bitmap.isRecycled) bitmap.recycle()
            processing.set(false)
            updateStatus("Ошибка обработки кадра: ${error.localizedMessage ?: "unknown"}")
        }
    }

    private fun sendCalibrationStatus(message: String) {
        sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName).putExtra(EXTRA_STATUS_TEXT, message))
    }

    private fun showCalibrationCapture(key: String) {
        calibrationOverlay?.let { old -> try { windowManager.removeView(old) } catch (_: Exception) { } }
        val title = when (key) {
            "price_field" -> "ОТМЕТЬ ПОЛЕ ЦЕНЫ"
            "place_bid" -> "ОТМЕТЬ КНОПКУ ВЫСТАВЛЕНИЯ"
            else -> "ОТМЕТЬ КНОПКУ ОТМЕНЫ"
        }
        val density = resources.displayMetrics.density
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(24, 0, 0, 0))
            isClickable = true
            val hint = TextView(this@ScreenCaptureOcrService).apply {
                text = title + "\nКоснись элемента один раз. Игра не получит это касание."
                textSize = 14f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding((16 * density).toInt(), (14 * density).toInt(), (16 * density).toInt(), (14 * density).toInt())
                background = GradientDrawable().apply {
                    setColor(Color.rgb(85, 10, 34))
                    cornerRadius = 18 * density
                    setStroke((2 * density).toInt(), Color.rgb(224, 35, 75))
                }
            }
            addView(hint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
                leftMargin = (18 * density).toInt()
                rightMargin = (18 * density).toInt()
                topMargin = (64 * density).toInt()
            })
        }
        overlay.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                val x = event.rawX.toInt()
                val y = event.rawY.toInt()
                try { windowManager.removeView(overlay) } catch (_: Exception) { }
                calibrationOverlay = null
                getSharedPreferences("market_calibration", MODE_PRIVATE).edit()
                    .putInt(key + "_x", x).putInt(key + "_y", y).apply()
                sendBroadcast(Intent(ACTION_CALIBRATION_RESULT).setPackage(packageName).apply {
                    putExtra(EXTRA_CALIBRATION_KEY, key)
                    putExtra(EXTRA_CALIBRATION_X, x)
                    putExtra(EXTRA_CALIBRATION_Y, y)
                })
                refreshPanelCalibrationStatus()
                sendCalibrationStatus("Точка записана: $x, $y")
            }
            true
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        try {
            windowManager.addView(overlay, params)
            calibrationOverlay = overlay
            sendCalibrationStatus("Коснись нужного элемента на экране")
        } catch (error: Exception) {
            sendCalibrationStatus("Ошибка калибровки: ${error.message ?: "unknown"}")
        }
    }
    private fun isAccessibilityAutomationEnabled(): Boolean {
        val enabledServices = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val expected = ComponentName(this, MarketSniperAccessibilityService::class.java).flattenToString()
        return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun updateStatus(message: String) {
        overlayStatus?.post { overlayStatus?.text = message }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message))
        sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName).putExtra(EXTRA_STATUS_TEXT, message))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Market Sniper screen capture", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification {
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID).setContentTitle("Market Sniper")
                .setContentText(message).setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("Market Sniper").setContentText(message)
                .setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
        }
    }

    override fun onDestroy() {
        calibrationHandler.removeCallbacksAndMessages(null)
        if (accessibilityStatusRegistered) {
            try { unregisterReceiver(accessibilityStatusReceiver) } catch (_: Exception) { }
            accessibilityStatusRegistered = false
        }
        getSharedPreferences("market_runtime", MODE_PRIVATE).edit().putBoolean("capture_running", false).apply()
        try {
            calibrationOverlay?.let { windowManager.removeView(it) }
        } catch (_: Exception) { }
        calibrationOverlay = null
        try {
            overlayRoot?.let { windowManager.removeView(it) }
        } catch (_: Exception) { }
        overlayRoot = null
        virtualDisplay?.release()
        imageReader?.close()
        projection?.stop()
        workerThread?.quitSafely()
        recognizer.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
