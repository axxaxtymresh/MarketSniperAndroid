package com.marketsniper

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * Reads the active app's semantic UI tree. It deliberately does not guess
 * screen coordinates: controls are reported only when Android exposes them
 * as accessibility nodes.
 */
class MarketSniperAccessibilityService : AccessibilityService() {
    companion object {
        const val ACTION_RESULT = "com.marketsniper.ACCESSIBILITY_RESULT"
        const val EXTRA_RESULT = "tap_result"
        const val ACTION_SCAN = "com.marketsniper.ACCESSIBILITY_SCAN"
        const val ACTION_TREE_STATUS = "com.marketsniper.ACCESSIBILITY_TREE_STATUS"
        const val EXTRA_TREE_STATUS = "tree_status"
        private const val MAX_NODES = 700
    }

    private var lastReport = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        scanActiveWindow()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            scanActiveWindow()
        }
    }

    override fun onInterrupt() {
        publish("Специальные возможности прерваны")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SCAN) scanActiveWindow()
        return super.onStartCommand(intent, flags, startId)
    }

    private fun scanActiveWindow() {
        val root = rootInActiveWindow
        if (root == null) {
            publish("Экран не отдаёт дерево элементов Android")
            return
        }

        val editable = mutableListOf<String>()
        val buttons = mutableListOf<String>()
        var visited = 0

        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null || visited >= MAX_NODES) return
            visited++
            if (!node.isVisibleToUser) return

            val text = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty()
            val label = listOf(text, description).filter { it.isNotBlank() }.distinct().joinToString(" / ")
            val className = node.className?.toString().orEmpty()

            if (node.isEditable || className.contains("EditText", ignoreCase = true)) {
                editable.add(label.ifBlank { className })
            }
            if (node.isClickable || className.contains("Button", ignoreCase = true)) {
                if (label.isNotBlank()) buttons.add(label)
            }

            for (index in 0 until node.childCount) visit(node.getChild(index))
        }

        visit(root)
        val packageName = root.packageName?.toString().orEmpty()
        val marketWords = (editable + buttons).joinToString(" ").lowercase(Locale.ROOT)
        val hasBuy = listOf("купить", "покуп", "заявк", "buy").any { marketWords.contains(it) }
        val hasSell = listOf("продать", "продаж", "sell").any { marketWords.contains(it) }
        val hasCancel = listOf("отмен", "снять", "cancel").any { marketWords.contains(it) }

        val report = buildString {
            append("Дерево Android: доступно • ")
            append("элементов: ").append(visited).append("\n")
            append("Поле ввода: ").append(if (editable.isEmpty()) "не найдено" else editable.distinct().take(3).joinToString("; ")).append("\n")
            append("Кнопки рынка: ")
            val detected = mutableListOf<String>()
            if (hasBuy) detected.add("покупка/заявка")
            if (hasSell) detected.add("продажа/лот")
            if (hasCancel) detected.add("отмена")
            append(if (detected.isEmpty()) "не распознаны" else detected.joinToString(", "))
            append("\n")
            append("Приложение: ").append(packageName)
            if (editable.isEmpty() || (!hasBuy && !hasSell && !hasCancel)) {
                append("\nИгра может рисовать рынок как графику: тогда Android не предоставляет кнопки для нажатия без координат.")
            }
        }

        root.recycle()
        if (report != lastReport) {
            lastReport = report
            publish(report)
        }
    }

    private fun publish(message: String) {
        sendBroadcast(Intent(ACTION_TREE_STATUS).setPackage(packageName)
            .putExtra(EXTRA_TREE_STATUS, message))
    }
}
