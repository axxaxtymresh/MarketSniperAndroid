package com.marketsniper
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class MarketSniperAccessibilityService : AccessibilityService() {
 private var tapReceiverRegistered = false
 private val tapReceiver = object : BroadcastReceiver() {
  override fun onReceive(context: Context?, intent: Intent?) {
   if (intent?.action != ACTION_TAP) return
   val x = intent.getFloatExtra(EXTRA_X, -1f)
   val y = intent.getFloatExtra(EXTRA_Y, -1f)
   val duration = intent.getLongExtra(EXTRA_DURATION, 70L).coerceIn(1L, 1000L)
   val metrics = resources.displayMetrics
   if (x < 0f || y < 0f || x >= metrics.widthPixels || y >= metrics.heightPixels) {
    sendResult("Координаты вне экрана")
   } else {
    dispatchTap(x, y, duration)
   }
  }
 }
 companion object {
  const val ACTION_TAP = "com.marketsniper.ACCESSIBILITY_TAP"
  const val EXTRA_X = "tap_x"
  const val EXTRA_Y = "tap_y"
  const val EXTRA_DURATION = "tap_duration"
  const val ACTION_RESULT = "com.marketsniper.ACCESSIBILITY_RESULT"
  const val EXTRA_RESULT = "tap_result"
 }
 override fun onServiceConnected() {
  super.onServiceConnected()
  if (!tapReceiverRegistered) {
   val filter = IntentFilter(ACTION_TAP)
   if (Build.VERSION.SDK_INT >= 33) registerReceiver(tapReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
   else registerReceiver(tapReceiver, filter)
   tapReceiverRegistered = true
  }
  sendResult("Автонажатия подключены и готовы")
 }
 override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
 override fun onInterrupt() { sendResult("Сервис нажатий прерван") }
 override fun onDestroy() {
  if (tapReceiverRegistered) {
   unregisterReceiver(tapReceiver)
   tapReceiverRegistered = false
  }
  super.onDestroy()
 }
 override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
  if (intent?.action == ACTION_TAP) {
   val x = intent.getFloatExtra(EXTRA_X, -1f)
   val y = intent.getFloatExtra(EXTRA_Y, -1f)
   val duration = intent.getLongExtra(EXTRA_DURATION, 70L).coerceIn(1L, 1000L)
   if (x < 0f || y < 0f) sendResult("Некорректные координаты касания") else dispatchTap(x, y, duration)
  }
  return super.onStartCommand(intent, flags, startId)
 }
 private fun dispatchTap(x: Float, y: Float, duration: Long) {
  val path = Path().apply { moveTo(x, y); lineTo(x, y) }
  val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
  val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
   override fun onCompleted(gestureDescription: GestureDescription?) { sendResult("Касание выполнено: ${x.toInt()}, ${y.toInt()}") }
   override fun onCancelled(gestureDescription: GestureDescription?) { sendResult("Касание отменено системой") }
  }, null)
  if (!accepted) sendResult("Android отклонил касание")
 }
 private fun sendResult(message: String) {
  sendBroadcast(Intent(ACTION_RESULT).setPackage(packageName).putExtra(EXTRA_RESULT, message))
 }
}