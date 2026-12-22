package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.Intent
import android.os.PowerManager
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.accessibility.*
import android.view.inputmethod.EditorInfo
import inc.`fun`.joyride.MainActivity
import inc.`fun`.joyride.StartWidget

class SkydiveWindows : AccessibilityService() {
    companion object {
        var instance: SkydiveWindows? = null
            private set
    }
    private var fastPanel: View? = null
    private fun closeFast() {
        val view = fastPanel ?: return
        fastPanel = null
        if (view.isAttachedToWindow) getSystemService(WindowManager::class.java)!!.removeViewImmediate(view)
    }
    internal fun cancelFastAction() = closeFast()
    internal fun offerFast(cmd: inc.`fun`.joyride.plan.Phone.Command) {
        closeFast()
        val panel = android.widget.LinearLayout(this)
        val confirmButton = android.widget.Button(this).apply {
            text = cmd.label
            maxLines = 2
            maxWidth = (resources.displayMetrics.widthPixels * .72f).toInt()
            filterTouchesWhenObscured = true
        }
        panel.addView(confirmButton)
        panel.addView(android.widget.Button(this).apply {
            text = "×"
            contentDescription = "Cancel"
            setOnClickListener { closeFast() }
        })
        val lp = WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            android.graphics.PixelFormat.TRANSLUCENT).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
            y = (resources.displayMetrics.density*48).toInt()
        }
        getSystemService(WindowManager::class.java)!!.addView(panel,lp)
        fastPanel = panel
        val deadline = android.os.SystemClock.elapsedRealtime()+30000
        panel.postDelayed({ if (fastPanel===panel) closeFast() },30000)
        confirmButton.setOnClickListener {
            if (fastPanel!==panel) return@setOnClickListener
            closeFast()
            val ok = runCatching {
                check(android.os.SystemClock.elapsedRealtime()<deadline && SkydiveForeground.active==null)
                val t = requireNotNull(target())
                check(t.app !in setOf("com.android.settings","com.android.systemui","com.miui.securitycenter"))
                val root = requireNotNull(rootInActiveWindow)
                check(root.windowId==t.id && root.packageName?.toString()==t.app)
                if (cmd.action=="back") return@runCatching performGlobalAction(GLOBAL_ACTION_BACK)
                val queue = ArrayDeque<AccessibilityNodeInfo>()
                queue.add(root)
                val matches = mutableListOf<AccessibilityNodeInfo>()
                var visited = 0
                while (queue.isNotEmpty()) {
                    check(++visited <= 600)
                    val node = queue.removeFirst()
                    check(!node.isPassword)
                    if (node.isVisibleToUser && node.isEnabled) {
                        if (cmd.action=="scroll" && node.isScrollable) matches.add(node)
                        if (cmd.action=="tap" && node.isClickable &&
                            listOf(node.text,node.contentDescription).any { it?.toString()?.equals(cmd.value,true)==true }) matches.add(node)
                    }
                    check(queue.size+node.childCount<=600)
                    for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
                }
                val node = matches.single()
                check(node.refresh() && node.isVisibleToUser && node.isEnabled && !node.isPassword && target()?.id==t.id)
                node.performAction(when {
                    cmd.action=="tap" -> AccessibilityNodeInfo.ACTION_CLICK
                    cmd.value=="up" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                })
            }.getOrDefault(false)
            if (!ok) android.widget.Toast.makeText(this,"No unique safe target",android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    override fun onServiceConnected() {
        instance = this
        // Restore Joy if Android killed the previous process before the session could end.
        StartWidget.refresh(this)
        MainActivity.update()
    }
    override fun onUnbind(intent: Intent): Boolean {
        inc.`fun`.joyride.FastSession.active?.end()
        closeFast()
        dismissEndAlert()
        binding = null
        instance = null
        SkydiveForeground.active?.end()
        MainActivity.update()
        return super.onUnbind(intent)
    }
    override fun onInterrupt() { inc.`fun`.joyride.FastSession.active?.end(); closeFast(); SkydiveForeground.active?.end() }
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        inc.`fun`.joyride.FastSession.active?.screenCheck()
        if(event.eventType==AccessibilityEvent.TYPE_TOUCH_INTERACTION_START) inc.`fun`.joyride.FastSession.active?.userTouchedScreen()
        if (fastPanel != null && getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked) closeFast()
        val active = SkydiveForeground.active ?: return
        if (event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START) active.interruptInput()
        active.observe()
    }

    // The non-interactive pill outlives the foreground session.
    private var endAlert: View? = null

    internal fun dismissEndAlert() {
        val banner = endAlert ?: return
        endAlert = null
        if (banner.parent != null) getSystemService(WindowManager::class.java)?.removeViewImmediate(banner)
    }

    internal fun keepEndPill(pill: View, durationMs: Long) {
        dismissEndAlert()
        endAlert = pill
        pill.postDelayed({ if (endAlert === pill) dismissEndAlert() }, durationMs)
    }

    // Some editors offer an Android input connection without exposing a view tree.
    // A new input session retires old pictures, even for two fields in the same window.
    class Binding(val window: Int, val app: String) {
        fun matches(id: Int, pkg: String?, type: Int) =
            window == id && app.isNotBlank() && app == pkg &&
                type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT && !SkydiveEditor.sensitive(type)
    }
    private var binding: Binding? = null

    internal fun clearBinding() { binding = null }

    override fun onCreateInputMethod() = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            val active = SkydiveForeground.active ?: return
            val window = windows.firstOrNull { it.isFocused }
            binding = if (window != null && window.isActive && attribute.packageName != null)
                Binding(window.id, attribute.packageName) else null
            active.observe()
        }
        override fun onFinishInput() {
            super.onFinishInput()
            binding = null
            SkydiveForeground.active?.observe()
        }
    }

    data class Target(val id: Int, val app: String, val keyboard: Int?, val editor: AccessibilityNodeInfo?,
                      val input: Binding? = null)
    fun target(): Target? {
        if (instance !== this || getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked ||
            !getSystemService(PowerManager::class.java)!!.isInteractive) return null
        val all = windows
        val focused = all.firstOrNull { it.isFocused } ?: return null
        if (focused.displayId != 0) return null
        if (binding?.window != focused.id) binding = null
        val root = focused.root
        // A system window must identify itself through its tree, never a stale editor binding.
        if (focused.type != AccessibilityWindowInfo.TYPE_APPLICATION && root == null) return null
        val input = if (root == null) {
            val bound = binding ?: return null
            val ime = inputMethod ?: return null
            val info = ime.currentInputEditorInfo ?: return null
            if (!focused.isActive || !ime.currentInputStarted || ime.currentInputConnection == null ||
                !bound.matches(focused.id, info.packageName, info.inputType)) return null
            bound
        } else null
        val pkg = root?.packageName?.toString() ?: input?.app ?: return null
        if (pkg == packageName || !navigationAllowed(focused.type, pkg, root)) return null
        val field = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (field != null && (field.isPassword || SkydiveEditor.sensitive(field.inputType))) return null
        return Target(focused.id, pkg, all.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.id,
            field?.takeIf { it.isEditable }, input)
    }
}

// Match specific panel contents because System UI also owns confirmation dialogs.
private val systemPanelIds = listOf(
    "notification_stack_scroller", "qs_panel", "quick_settings_panel",
    "volume_panel_expand_view_contents"
)

private fun AccessibilityNodeInfo.isNavigationPanel(): Boolean {
    if (systemPanelIds.any { findAccessibilityNodeInfosByViewId("com.android.systemui:id/$it").isNotEmpty() })
        return true

    // Compose exposes VolumePanel on a virtual node that Android's ID search can miss.
    // Look only near the root so unrelated dialogs never require a full tree walk.
    val pending = ArrayDeque<AccessibilityNodeInfo>()
    pending.add(this)
    var remaining = 24
    while (pending.isNotEmpty()) {
        val node = pending.removeFirst()
        if (node.viewIdResourceName == "com.android.systemui:id/VolumePanel") return true
        for (i in 0 until minOf(node.childCount, remaining)) {
            remaining--
            node.getChild(i)?.let(pending::addLast)
        }
    }
    return false
}

internal fun navigationAllowed(type: Int, pkg: String, root: AccessibilityNodeInfo?): Boolean {
    if (type != AccessibilityWindowInfo.TYPE_APPLICATION && type != AccessibilityWindowInfo.TYPE_SYSTEM) return false
    return when (pkg) {
        "com.android.systemui" -> root?.isNavigationPanel() == true
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.android.packageinstaller", "com.google.android.packageinstaller" -> false
        else -> type == AccessibilityWindowInfo.TYPE_APPLICATION
    }
}
