package com.marketsniper

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/** Semantic UI automation only; never taps guessed screen coordinates. */
class MarketSniperAccessibilityService : AccessibilityService() {
    companion object {
        const val ACTION_RESULT = "com.marketsniper.ACCESSIBILITY_RESULT"
        const val EXTRA_RESULT = "tap_result"
        const val ACTION_SCAN = "com.marketsniper.ACCESSIBILITY_SCAN"
        const val ACTION_TREE_STATUS = "com.marketsniper.ACCESSIBILITY_TREE_STATUS"
        const val EXTRA_TREE_STATUS = "tree_status"
        const val ACTION_SNIPE_CANDIDATE = "com.marketsniper.SNIPE_CANDIDATE"
        const val EXTRA_BID_CENTS = "bid_price_cents"
        private const val MAX_NODES = 700
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastReport = ""
    private var pendingBid = false
    private var pendingPrice = 0L
    private var pendingSince = 0L
    private var receiverRegistered = false

    private val candidateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_SCAN -> scanActiveWindow()
                ACTION_SNIPE_CANDIDATE -> {
                    val price = intent.getLongExtra(EXTRA_BID_CENTS, 0L)
                    if (price > 0L) submitCandidate(price)
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(ACTION_SNIPE_CANDIDATE)
                addAction(ACTION_SCAN)
            }
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(candidateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(candidateReceiver, filter)
            receiverRegistered = true
        }
        publish("Служба Market Sniper подключена. Открой рынок Standoff 2 для проверки.")
        scanActiveWindow()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            if (pendingBid) checkFillState()
            scanActiveWindow()
        }
    }

    override fun onInterrupt() { publish("Специальные возможности прерваны") }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (receiverRegistered) {
            try { unregisterReceiver(candidateReceiver) } catch (_: Exception) { }
            receiverRegistered = false
        }
        super.onDestroy()
    }

    private fun isGamePackage(pkg: String): Boolean =
        pkg.contains("standoff", true) || pkg.contains("axlebolt", true)

    private fun collectNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null || result.size >= MAX_NODES || !node.isVisibleToUser) return
            result.add(node)
            for (i in 0 until node.childCount) visit(node.getChild(i))
        }
        visit(root)
        return result
    }

    private fun label(node: AccessibilityNodeInfo): String =
        listOf(node.text?.toString(), node.contentDescription?.toString(), node.hintText?.toString())
            .filterNotNull().map { it.trim() }.filter { it.isNotBlank() }
            .distinct().joinToString(" ").lowercase(Locale.ROOT)

    private fun scanActiveWindow() {
        val root = rootInActiveWindow ?: run { publish("Экран не отдаёт дерево элементов Android"); return }
        val nodes = collectNodes(root)
        val pkg = root.packageName?.toString().orEmpty()
        val editableCount = nodes.count { it.isEditable || it.className?.toString()?.contains("EditText", true) == true }
        val labels = nodes.filter { it.isClickable || it.className?.toString()?.contains("Button", true) == true }
            .map { label(it) }.filter { it.isNotBlank() }
        val report = buildString {
            append("Дерево Android: доступно • элементов: ").append(nodes.size).append("\n")
            append("Игра: ").append(if (isGamePackage(pkg)) "Standoff 2" else pkg.ifBlank { "не определена" }).append("\n")
            append("Поле ввода: ").append(if (editableCount == 0) "не найдено" else "найдено " + editableCount).append("\n")
            append("Кнопки: ").append(if (labels.isEmpty()) "не найдены" else labels.distinct().take(5).joinToString("; "))
            if (!isGamePackage(pkg)) append("\nОткрой рынок Standoff 2 для проверки элементов.")
            else if (editableCount == 0 || labels.isEmpty()) append("\nРынок не предоставляет нужные элементы Android; автонажатие недоступно без координат.")
        }
        root.recycle()
        if (report != lastReport) { lastReport = report; publish(report) }
    }

    private fun submitCandidate(priceCents: Long) {
        if (!getSharedPreferences("market_runtime", MODE_PRIVATE).getBoolean("auto_enabled", false)) return
        if (pendingBid) { publish("Авто: предыдущая заявка ещё ожидает результата"); return }
        val root = rootInActiveWindow ?: run { publish("Авто: не удалось прочитать экран"); return }
        val pkg = root.packageName?.toString().orEmpty()
        if (!isGamePackage(pkg)) {
            publish("Авто: открой рынок Standoff 2 — сейчас активен другой экран")
            root.recycle()
            return
        }
        val nodes = collectNodes(root)
        val editable = nodes.filter { it.isEditable && it.isEnabled && it.isVisibleToUser }
        val submitWords = listOf("купить", "создать заявку", "разместить", "выставить", "buy", "place order", "submit")
        val submit = nodes.filter { node ->
            node.isClickable && node.isEnabled && submitWords.any { label(node).contains(it) }
        }.distinctBy { label(it) }
        if (editable.size != 1 || submit.size != 1) {
            publish("Авто остановлено: нужно ровно одно поле цены и одна кнопка выставления. Полей: " +
                editable.size + ", кнопок: " + submit.size)
            root.recycle()
            return
        }
        val field = editable.single()
        val button = submit.single()
        val priceText = MarketSniperEngine.formatPrice(priceCents)
        val focused = field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val set = focused && field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, priceText)
        })
        val clicked = set && button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        root.recycle()
        if (!clicked) { publish("Авто: Android не подтвердил ввод цены или нажатие"); return }
        pendingBid = true
        pendingPrice = priceCents
        pendingSince = SystemClock.elapsedRealtime()
        publish("Отправлена заявка " + priceText + ". Проверяю исполнение 2 секунды.")
        handler.postDelayed({ expirePendingBid() }, MarketSniperEngine.UNFILLED_BID_TIMEOUT_MS)
    }

    private fun checkFillState() {
        if (!pendingBid) return
        val root = rootInActiveWindow ?: return
        val words = collectNodes(root).joinToString(" ") { label(it) }
        root.recycle()
        val filledWords = listOf("исполнена", "куплено", "заявка выполнена", "filled", "order completed", "успешно")
        if (filledWords.any { words.contains(it) }) {
            pendingBid = false
            publish("Заявка " + MarketSniperEngine.formatPrice(pendingPrice) + " отмечена как исполненная. Отмена не требуется.")
        }
    }

    private fun expirePendingBid() {
        if (!pendingBid) return
        val elapsed = SystemClock.elapsedRealtime() - pendingSince
        if (elapsed < MarketSniperEngine.UNFILLED_BID_TIMEOUT_MS) {
            handler.postDelayed({ expirePendingBid() }, MarketSniperEngine.UNFILLED_BID_TIMEOUT_MS - elapsed)
            return
        }
        val root = rootInActiveWindow
        if (root == null || !isGamePackage(root.packageName?.toString().orEmpty())) {
            root?.recycle()
            publish("2 секунды истекли, но экран игры недоступен. Заявка не отменена автоматически.")
            pendingBid = false
            return
        }
        val cancelWords = listOf("отменить заявку", "снять заявку", "отменить", "cancel order", "cancel")
        val cancel = collectNodes(root).filter { node ->
            node.isClickable && node.isEnabled && cancelWords.any { label(node).contains(it) }
        }.distinctBy { label(it) }
        val clicked = cancel.singleOrNull()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        root.recycle()
        pendingBid = false
        publish(if (clicked) "2 секунды без подтверждения исполнения: нажата доступная кнопка отмены."
            else "2 секунды истекли, но однозначная кнопка отмены не найдена. Нужна проверка вручную.")
    }

    private fun publish(message: String) {
        sendBroadcast(Intent(ACTION_TREE_STATUS).setPackage(packageName)
            .putExtra(EXTRA_TREE_STATUS, message))
    }
}
