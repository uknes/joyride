package inc.`fun`.joyride.plan

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.provider.AlarmClock
import android.view.accessibility.AccessibilityNodeInfo
import android.accessibilityservice.AccessibilityService
import android.widget.Toast
import inc.`fun`.joyride.skydive.SkydiveWindows
import inc.`fun`.joyride.skydive.SkydiveForeground
import org.json.JSONObject

internal object Phone {
    fun fastest(models: List<PlanResponses.Model>): PlanResponses.Model? = listOf("instant","fast","mini","nano").firstNotNullOfOrNull { tag -> models.firstOrNull { (it.slug+" "+it.displayName).contains(tag,true) } } ?: models.firstOrNull()
    const val prompt = """You are Capri, a concise friendly cyberpunk phone companion. Answer in the user's language. For normal chat answer naturally in plain text. Only if the latest user explicitly requests an Android action, return exactly one JSON object with keys action and value, no markdown. Available actions: open (app display name), settings (wifi, bluetooth, display or general), search (web query), maps (place), dial (number), sms (number, opens draft), timer (integer seconds), home (empty), back (empty), scroll (up or down), tap (exact visible label). For back, tap and scroll the user will switch to the target screen and confirm. You cannot see their screen. Never claim execution. Ask for missing details. No payments, permission grants or destructive actions."""
    val actions = setOf("open","settings","search","maps","dial","sms","timer","home","back","scroll","tap")
    data class Command(val action: String, val value: String) {
        val label get() = action.replaceFirstChar { it.uppercase() } + if (value.isEmpty()) "" else " · $value"
    }
    fun parse(raw: String): Command? = runCatching {
        val text = raw.trim()
        require(text.startsWith("{") && text.endsWith("}"))
        val obj = JSONObject(text)
        val action = obj.getString("action")
        val value = obj.optString("value").trim()
        require(action in actions && value.length<=200 && value.none { it.isISOControl() })
        require(value.isNotBlank() || action in setOf("home","back"))
        when (action) {
            "dial","sms" -> require(value.matches(Regex("[+]?[0-9 -]{3,24}")))
            "timer" -> require(value.toInt() in 1..86400)
            "scroll" -> require(value in setOf("up","down"))
            "home","back" -> require(value.isEmpty())
        }
        Command(action,value)
    }.getOrNull()

    fun offer(a: Activity, cmd: Command) {
        AlertDialog.Builder(a).setTitle(cmd.label).setNegativeButton("Cancel",null)
            .setPositiveButton("Continue") { _,_ ->
                runCatching { execute(a,cmd) }.onFailure { Toast.makeText(a,"Action unavailable",Toast.LENGTH_SHORT).show() }
            }.show()
    }
    private fun execute(a: Activity, cmd: Command) {
        val v = cmd.value
        val intent = when(cmd.action) {
            "open" -> {
                val pm = a.packageManager
                val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
                val match = apps.filter { it.loadLabel(pm).toString().equals(v,true) }.singleOrNull()
                    ?: apps.filter { it.loadLabel(pm).toString().contains(v,true) }.single()
                Intent.makeMainActivity(android.content.ComponentName(match.activityInfo.packageName,match.activityInfo.name))
            }
            "home" -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            "settings" -> Intent(when(v.lowercase()) {
                "wifi" -> Settings.ACTION_WIFI_SETTINGS
                "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "display" -> Settings.ACTION_DISPLAY_SETTINGS
                else -> Settings.ACTION_SETTINGS
            })
            "maps" -> Intent(Intent.ACTION_VIEW,Uri.parse("geo:0,0?q="+Uri.encode(v)))
            "search" -> Intent(Intent.ACTION_VIEW,Uri.parse("https://www.google.com/search?q="+Uri.encode(v)))
            "dial" -> Intent(Intent.ACTION_DIAL,Uri.fromParts("tel",v,null))
            "sms" -> Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",v,null))
            "timer" -> Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH,v.toInt()).putExtra(AlarmClock.EXTRA_SKIP_UI,false)
            "back","scroll","tap" -> {
                val service = SkydiveWindows.instance
                if (service == null) {
                    AlertDialog.Builder(a).setTitle("Enable Capri Controls").setMessage("Allow Accessibility for this action, then try again.")
                        .setPositiveButton("Settings") { _,_ -> a.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        .setNegativeButton("Cancel",null).show()
                } else {
                    require(SkydiveForeground.active==null)
                    service.offerFast(cmd)
                    a.moveTaskToBack(true)
                }
                return
            }
            else -> return
        }
        a.startActivity(intent)
    }
}
