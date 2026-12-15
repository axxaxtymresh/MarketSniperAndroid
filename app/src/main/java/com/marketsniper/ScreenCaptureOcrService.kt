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
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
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

    private lateinit var windowManager: WindowManager
    private var overlayRoot: LinearLayout? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var overlayStatus: TextView? = null
    private var collapsed = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.rgb(30, 7, 15))
                cornerRadius = 14 * density
                setStroke((1 * density).toInt(), Color.rgb(210, 28, 62))
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "MARKET SNIPER"
            setTextColor(Color.rgb(245, 45, 80))
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setPadding(0, 0, (12 * density).toInt(), 0)
        }
        val collapseButton = Button(this).apply {
            text = "—"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.rgb(95, 12, 35)); cornerRadius = 8 * density }
            setOnClickListener { toggleCollapsed() }
        }
        val stopButton = Button(this).apply {
            text = "STOP"
            textSize = 11f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.rgb(174, 13, 48)); cornerRadius = 8 * density }
            setOnClickListener { stopSelf() }
        }
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(collapseButton)
        header.addView(stopButton)

        overlayStatus = TextView(this).apply {
            text = "Подключение OCR…"
            setTextColor(Color.rgb(255, 220, 228))
            textSize = 12f
            maxLines = 3
            setPadding(0, (6 * density).toInt(), 0, 0)
        }
        panel.addView(header)
        panel.addView(overlayStatus)

        val params = WindowManager.LayoutParams(
            (300 * density).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (12 * density).toInt()
            y = (100 * density).toInt()
        }

        header.setOnTouchListener(object : View.OnTouchListener {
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

    private fun toggleCollapsed() {
        val panel = overlayRoot ?: return
        if (collapsed) {
            overlayStatus?.visibility = View.VISIBLE
            (panel.getChildAt(0) as? LinearLayout)?.getChildAt(1)?.let { (it as? Button)?.text = "—" }
        } else {
            overlayStatus?.visibility = View.GONE
            (panel.getChildAt(0) as? LinearLayout)?.getChildAt(1)?.let { (it as? Button)?.text = "+" }
        }
        collapsed = !collapsed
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
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return cropped
    }

    private fun runOcr(bitmap: Bitmap) {
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result ->
                val allText = result.text
                val regex = Regex("(?<![0-9])([0-9]{1,7}[.,][0-9]{2})(?![0-9])")
                val prices = regex.findAll(allText).map { it.groupValues[1].replace(',', '.') }.distinct().take(5).toList()
                val message = when {
                    prices.isNotEmpty() -> "Цены: ${prices.joinToString(", ")}"
                    allText.isNotBlank() -> allText.replace("\n", " ").take(110)
                    else -> "Экран захвачен • текст не найден"
                }
                updateStatus(message)
            }
            .addOnFailureListener { error -> updateStatus("Ошибка OCR: ${error.localizedMessage ?: "unknown"}") }
            .addOnCompleteListener {
                bitmap.recycle()
                processing.set(false)
            }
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
