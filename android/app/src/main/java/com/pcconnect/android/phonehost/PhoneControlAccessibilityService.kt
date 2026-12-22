package com.pcconnect.android.phonehost

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * AccessibilityService enabling full-screen touch taps, swipes, scrolling, global navigation actions
 * (Back/Home/Recents/Notifications/Quick Settings/Lock/Power), IME submit, and text input on Android.
 */
class PhoneControlAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        super.onDestroy()
    }

    fun performTap(nx: Double, ny: Double) {
        mainHandler.post {
            val (width, height) = realDisplaySize()
            val x = (nx.coerceIn(0.0, 1.0) * (width - 1)).toFloat().coerceAtLeast(1f)
            val y = (ny.coerceIn(0.0, 1.0) * (height - 1)).toFloat().coerceAtLeast(1f)
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
    }

    fun performLongPress(nx: Double, ny: Double, durationMs: Long = 650L) {
        mainHandler.post {
            val (width, height) = realDisplaySize()
            val x = (nx.coerceIn(0.0, 1.0) * (width - 1)).toFloat().coerceAtLeast(1f)
            val y = (ny.coerceIn(0.0, 1.0) * (height - 1)).toFloat().coerceAtLeast(1f)
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(450L, 1800L))
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
    }

    fun performSwipe(x1n: Double, y1n: Double, x2n: Double, y2n: Double, durationMs: Long = 240L) {
        mainHandler.post {
            val (width, height) = realDisplaySize()
            val x1 = (x1n.coerceIn(0.0, 1.0) * (width - 1)).toFloat().coerceAtLeast(1f)
            val y1 = (y1n.coerceIn(0.0, 1.0) * (height - 1)).toFloat().coerceAtLeast(1f)
            val x2 = (x2n.coerceIn(0.0, 1.0) * (width - 1)).toFloat().coerceAtLeast(1f)
            val y2 = (y2n.coerceIn(0.0, 1.0) * (height - 1)).toFloat().coerceAtLeast(1f)
            val path = Path().apply {
                moveTo(x1, y1)
                lineTo(x2, y2)
            }
            val safeDuration = durationMs.coerceIn(80L, 900L)
            val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
    }

    fun performGlobal(action: String, onResult: ((Boolean) -> Unit)? = null) {
        mainHandler.post {
            val ok = when (action.lowercase()) {
                "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                "power" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
                "lock" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                } else {
                    false
                }
                "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                } else {
                    false
                }
                else -> false
            }
            onResult?.invoke(ok)
        }
    }

    fun injectText(text: String) {
        mainHandler.post {
            val focused = findBestEditableNode()
            if (focused != null) {
                val current = focused.text?.toString().orEmpty()
                val hint = focused.hintText?.toString().orEmpty()
                val baseText = if (current == hint && hint.isNotEmpty()) "" else current
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, baseText + text)
                }
                if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    return@post
                }
            }
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("PC Connect", text))
            focused?.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
    }

    fun injectKey(key: String) {
        mainHandler.post {
            val focused = findBestEditableNode()
            when (key.lowercase()) {
                "backspace" -> {
                    if (focused != null) {
                        val current = focused.text?.toString().orEmpty()
                        if (current.isNotEmpty()) {
                            val args = Bundle().apply {
                                putCharSequence(
                                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                    current.dropLast(1),
                                )
                            }
                            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                        }
                    }
                }
                "enter" -> {
                    if (focused != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        if (!focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                            injectText("\n")
                        }
                    } else {
                        injectText("\n")
                    }
                }
                "paste" -> focused?.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                "copy" -> focused?.performAction(AccessibilityNodeInfo.ACTION_COPY)
                "cut" -> focused?.performAction(AccessibilityNodeInfo.ACTION_CUT)
                "delete" -> {
                    if (focused != null) {
                        val current = focused.text?.toString().orEmpty()
                        if (current.isNotEmpty()) {
                            val args = Bundle().apply {
                                putCharSequence(
                                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                    current.dropLast(1),
                                )
                            }
                            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                        }
                    }
                }
                "tab" -> focused?.focusSearch(android.view.View.FOCUS_FORWARD)?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                "select_all" -> {
                    if (focused != null) {
                        val len = focused.text?.length ?: 0
                        val args = Bundle().apply {
                            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                        }
                        focused.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
                    }
                }
                "clear" -> {
                    if (focused != null) {
                        val args = Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                        }
                        focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    }
                }
            }
        }
    }

    private fun findBestEditableNode(): AccessibilityNodeInfo? {
        val direct = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (direct != null && direct.isEditable) return direct
        val root = rootInActiveWindow ?: return direct
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isEditable && (node.isFocused || node.isVisibleToUser)) {
                if (node.isFocused) return node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let(queue::addLast)
            }
        }
        return direct
    }

    @Suppress("DEPRECATION")
    private fun realDisplaySize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.currentWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            } else {
                val realMetrics = android.util.DisplayMetrics()
                wm.defaultDisplay?.getRealMetrics(realMetrics)
                if (realMetrics.widthPixels > 0 && realMetrics.heightPixels > 0) {
                    return realMetrics.widthPixels to realMetrics.heightPixels
                }
            }
        }
        val dm = resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
    }

    companion object {
        @Volatile
        var instance: PhoneControlAccessibilityService? = null
            private set

        private val mainHandler = Handler(Looper.getMainLooper())
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isEnabledInSettings(context: Context): Boolean {
            return runCatching {
                val expected = ComponentName(context, PhoneControlAccessibilityService::class.java).flattenToString()
                val shortExpected = "${context.packageName}/.phonehost.PhoneControlAccessibilityService"
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ).orEmpty()
                enabled.split(':').any { entry ->
                    entry.equals(expected, ignoreCase = true) || entry.equals(shortExpected, ignoreCase = true)
                }
            }.getOrDefault(false)
        }

        fun adjustVolume(context: Context, direction: Int) {
            val appCtx = context.applicationContext
            mainHandler.post {
                val audio = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@post
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            }
        }

        fun dispatchMediaKey(context: Context, keyCode: Int) {
            val appCtx = context.applicationContext
            mainHandler.post {
                val audio = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@post
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            }
        }
    }
}
