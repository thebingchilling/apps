package dev.deskcompat

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import org.json.JSONArray
import org.json.JSONObject

/** Tells Claude about touches, clicks and keys on one page. Claude acts on some things, such as links, only right after one.
 *  They are read from Android rather than from the page, because a page could make them up. */
class Input(private val of: () -> Int, private val send: (JSONObject) -> Unit) {
    private val id get() = of(); private var downX = 0f; private var downY = 0f; private var downAt = 0L; private var moved = false; private var button: String? = null
    private var replaying = false; private var seq = 0; private val held = HashMap<String, Pair<View, KeyEvent>>(); private val ui = Handler(Looper.getMainLooper())

    fun touch(v: View, e: MotionEvent) {
        val d = v.resources.displayMetrics.density
        fun say(type: String, b: String? = null) = send(msg("wc.event", "wc" to id, "e" to "input", "type" to type, "x" to (e.x / d).toInt(), "y" to (e.y / d).toInt(), "modifiers" to modifiers(e.metaState)).apply { if (b != null) put("button", b) })
        val mouse = e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; downAt = e.eventTime; moved = false
                if (mouse) { button = if (e.buttonState and MotionEvent.BUTTON_SECONDARY != 0) "right" else if (e.buttonState and MotionEvent.BUTTON_TERTIARY != 0) "middle" else "left"; say("mouseDown", button) } else say("touchStart") }
            MotionEvent.ACTION_POINTER_DOWN -> moved = true
            MotionEvent.ACTION_MOVE -> if (Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > ViewConfiguration.get(v.context).scaledTouchSlop) moved = true
            MotionEvent.ACTION_UP -> if (button != null) { say("mouseUp", button); button = null } else { say("touchEnd"); if (!moved && e.eventTime - downAt < ViewConfiguration.getLongPressTimeout()) say("gestureTap") }
            MotionEvent.ACTION_CANCEL -> { button = null; say("touchCancel") }
        }
    }

    fun key(v: View, e: KeyEvent): Boolean {
        if (replaying || e.flags and KeyEvent.FLAG_SOFT_KEYBOARD != 0 || e.action == KeyEvent.ACTION_MULTIPLE) return false
        val name = name(e) ?: return false; val down = e.action == KeyEvent.ACTION_DOWN
        val m = msg("key", "wc" to id, "type" to if (down) "keyDown" else "keyUp", "key" to name, "code" to code(e), "repeat" to (e.repeatCount > 0), "modifiers" to modifiers(e.metaState))
        val shortcut = down && !KeyEvent.isModifierKey(e.keyCode) && (e.isCtrlPressed || e.isMetaPressed || e.isAltPressed && e.unicodeChar == 0 || e.keyCode in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 || e.keyCode == KeyEvent.KEYCODE_ESCAPE)
        if (!shortcut) { send(m); return false }
        val rid = "k$id-${++seq}"; held[rid] = v to KeyEvent(e); send(m.put("rid", rid)); ui.postDelayed({ done(rid, false) }, 400); return true
    }
    fun done(rid: String, took: Boolean) { val (v, e) = held.remove(rid) ?: return; if (!took) replay(v, e) }
    private fun replay(v: View, e: KeyEvent) { replaying = true; try { v.dispatchKeyEvent(e) } finally { replaying = false } }
    fun press(v: View, code: Int, meta: Int) { val t = SystemClock.uptimeMillis(); for (a in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) replay(v, KeyEvent(t, t, a, code, 0, meta)) }

    private fun modifiers(m: Int) = JSONArray().apply { if (m and KeyEvent.META_SHIFT_ON != 0) put("shift"); if (m and KeyEvent.META_CTRL_ON != 0) put("control"); if (m and KeyEvent.META_ALT_ON != 0) put("alt"); if (m and KeyEvent.META_META_ON != 0) put("meta") }
    private fun code(e: KeyEvent) = when (e.keyCode) { in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> "Key${'A' + (e.keyCode - KeyEvent.KEYCODE_A)}"; in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> "Digit${e.keyCode - KeyEvent.KEYCODE_0}"; else -> NAMES[e.keyCode] ?: "" }
    private fun name(e: KeyEvent): String? = NAMES[e.keyCode] ?: if (e.keyCode in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12) "F${e.keyCode - KeyEvent.KEYCODE_F1 + 1}" else e.getUnicodeChar(e.metaState and (KeyEvent.META_SHIFT_MASK or KeyEvent.META_CAPS_LOCK_ON)).takeIf { it > 31 }?.let { String(Character.toChars(it)) }

    companion object {
        private val NAMES = mapOf(KeyEvent.KEYCODE_ESCAPE to "Escape", KeyEvent.KEYCODE_ENTER to "Enter", KeyEvent.KEYCODE_NUMPAD_ENTER to "Enter", KeyEvent.KEYCODE_TAB to "Tab", KeyEvent.KEYCODE_DEL to "Backspace", KeyEvent.KEYCODE_FORWARD_DEL to "Delete", KeyEvent.KEYCODE_DPAD_LEFT to "ArrowLeft", KeyEvent.KEYCODE_DPAD_RIGHT to "ArrowRight", KeyEvent.KEYCODE_DPAD_UP to "ArrowUp", KeyEvent.KEYCODE_DPAD_DOWN to "ArrowDown", KeyEvent.KEYCODE_MOVE_HOME to "Home", KeyEvent.KEYCODE_MOVE_END to "End", KeyEvent.KEYCODE_PAGE_UP to "PageUp", KeyEvent.KEYCODE_PAGE_DOWN to "PageDown", KeyEvent.KEYCODE_SHIFT_LEFT to "Shift", KeyEvent.KEYCODE_SHIFT_RIGHT to "Shift", KeyEvent.KEYCODE_CTRL_LEFT to "Control", KeyEvent.KEYCODE_CTRL_RIGHT to "Control", KeyEvent.KEYCODE_ALT_LEFT to "Alt", KeyEvent.KEYCODE_ALT_RIGHT to "Alt", KeyEvent.KEYCODE_META_LEFT to "Meta", KeyEvent.KEYCODE_META_RIGHT to "Meta")
        val TERMINAL = listOf(Triple("Esc", KeyEvent.KEYCODE_ESCAPE, 0), Triple("Tab", KeyEvent.KEYCODE_TAB, 0), Triple("^C", KeyEvent.KEYCODE_C, CTRL), Triple("^D", KeyEvent.KEYCODE_D, CTRL), Triple("^Z", KeyEvent.KEYCODE_Z, CTRL), Triple("←", KeyEvent.KEYCODE_DPAD_LEFT, 0), Triple("↑", KeyEvent.KEYCODE_DPAD_UP, 0), Triple("↓", KeyEvent.KEYCODE_DPAD_DOWN, 0), Triple("→", KeyEvent.KEYCODE_DPAD_RIGHT, 0))
        private const val CTRL = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    }
}
