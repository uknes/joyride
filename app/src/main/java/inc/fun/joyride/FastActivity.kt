package inc.`fun`.joyride

import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings
import android.app.AlertDialog
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.*
import android.view.ViewGroup.LayoutParams.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import inc.`fun`.joyride.art.dp
import inc.`fun`.joyride.plan.*
import inc.`fun`.joyride.skydive.SkydiveForeground
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class FastActivity : ComponentActivity() {
    private val scope = MainScope()
    private val prefs by lazy { getSharedPreferences("fast", MODE_PRIVATE) }
    private val login by lazy { PlanLogin(applicationContext) }
    private val api by lazy { PlanResponses(login::current) }
    private var models = emptyList<PlanResponses.Model>()
    private var selected: PlanResponses.Model? = null
    private var job: Job? = null
    private var cancelAuth: (() -> Unit)? = null
    private var foreground = CompletableDeferred<Unit>()
    private lateinit var avatar: AnimatedCapri
    private lateinit var status: TextView
    private lateinit var connect: Button
    private lateinit var picker: Button
    private lateinit var menu: Button
    private val dark = 0xff221d29.toInt()
    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startLive() else toast("Microphone permission is required")
    }
    private fun shape(color: Int) = GradientDrawable().apply { cornerRadius = dp(26).toFloat(); setColor(color) }
    private fun button(label: String, desc: String, color: Int=dark, action: () -> Unit) = Button(this).apply {
        text = label
        contentDescription = desc
        isAllCaps = false
        textSize = if (label.length==1) 22f else 15f
        setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        background = shape(color)
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(12),0,dp(12),0)
        filterTouchesWhenObscured = true
        setOnClickListener { action() }
    }
    private fun toast(s: String) = Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    private fun legacy() = startActivity(Intent(this,MainActivity::class.java))
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (SkydiveForeground.active!=null) { legacy(); finish(); return }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0xff100d17.toInt(),0xff25111f.toInt(),0xff0e0c14.toInt()))
            setOnApplyWindowInsetsListener { view, ins ->
                val safe = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                view.setPadding(safe.left+dp(16),safe.top+dp(10),safe.right+dp(16),safe.bottom+dp(14))
                ins
            }
        }
        val top = LinearLayout(this)
        picker = button("Fast  ▾","Choose mode") { choose() }
        menu = button("⋯","Options") { options() }
        top.addView(picker,WRAP_CONTENT,dp(46))
        top.addView(Space(this),LinearLayout.LayoutParams(0,1,1f))
        top.addView(menu,dp(48),dp(46))
        root.addView(top,MATCH_PARENT,WRAP_CONTENT)
        avatar = AnimatedCapri(this)
        root.addView(avatar,LinearLayout.LayoutParams(MATCH_PARENT,0,1f))
        status = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(0xffd0bfcb.toInt())
            textSize = 15f
            setPadding(0,0,0,dp(14))
        }
        root.addView(status,MATCH_PARENT,WRAP_CONTENT)
        connect = button("Start","Start Capri voice and screen session",0xffbd2349.toInt()) {
            if (FastSession.active != null) { FastSession.active?.end(); connect.postDelayed({ render() },300) }
            else if (!login.signedIn) authorize()
            else startLive()
        }
        root.addView(connect,MATCH_PARENT,dp(58))
        setContentView(root)
        render()
        if (login.signedIn && FastSession.active==null) loadModels()
    }
    override fun onResume() {
        super.onResume()
        foreground.complete(Unit)
        if (::connect.isInitialized) render()
    }
    override fun onPause() {
        foreground = CompletableDeferred()
        super.onPause()
    }
    override fun onDestroy() {
        cancelAuth?.invoke()
        scope.cancel()
        api.cancel()
        super.onDestroy()
    }
    private fun render() {
        val signed = login.signedIn
        val pending = job?.isActive==true
        val live = FastSession.active != null
        connect.text = when {
            live -> "End"
            pending -> "Connecting…"
            !signed -> "Connect ChatGPT"
            else -> "Start"
        }
        connect.isEnabled = !pending
        menu.isEnabled = !pending && !live
        picker.isEnabled = !pending && !live
        avatar.phase = if(pending) AnimatedCapri.Phase.THINKING else AnimatedCapri.Phase.IDLE
        status.text = if (live) "Session active" else if(pending) "Connecting…" else if(signed) "Microphone + screen" else ""
        status.visibility = if(status.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun startLive() {
        if (job?.isActive==true || FastSession.active!=null) return
        if (inc.`fun`.joyride.skydive.SkydiveWindows.instance==null) {
            AlertDialog.Builder(this).setTitle("Enable Capri Controls")
                .setMessage("Capri needs Accessibility to stay on screen, view the current screen, and perform spoken controls.")
                .setPositiveButton("Settings") { _,_ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                .setNegativeButton("Cancel",null).show()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) {
            microphone.launch(Manifest.permission.RECORD_AUDIO); return
        }
        task {
            if (selected==null) refreshModels()
            val model=selected ?: return@task
            startForegroundService(Intent(this,FastSession::class.java).putExtra("model",model.slug))
            repeat(20) { if(FastSession.active==null) delay(50) }
            if(FastSession.active!=null) moveTaskToBack(true) else toast("Session could not start")
        }
    }

    private fun task(block: suspend () -> Unit) {
        if(job?.isActive==true) return
        job = scope.launch(start=CoroutineStart.LAZY) {
            try { block() }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                if(isActive) toast(when(e) {
                    is PlanResponses.HttpError -> when(e.status) {
                        401 -> "Sign in again from the menu"
                        403 -> "Model or plan access denied"
                        429 -> "ChatGPT usage limit reached. Try later."
                        else -> "ChatGPT returned HTTP "+e.status
                    }
                    is ChatLogin.ExchangeFailed -> "Sign-in failed (HTTP "+e.status+")"
                    is ChatLogin.Denied -> "Sign-in canceled"
                    is java.io.IOException -> if(e.message=="ChatGPT plan limit reached") e.message!! else "Connection interrupted. Check your network."
                    else -> "Could not verify the account or response. Try again."
                })
            } finally {
                cancelAuth=null
                job=null
                if (!isDestroyed) render()
            }
        }
        job!!.start()
        render()
    }
    private fun authorize() {
        if(job?.isActive==true) return
        task {
            val service = Intent(this,SignInService::class.java)
            try {
                withContext(Dispatchers.IO) {
                    login.login({ uri, stop ->
                        withContext(Dispatchers.Main) {
                            cancelAuth=stop
                            startForegroundService(service)
                            startActivity(Intent(Intent.ACTION_VIEW,uri))
                            false
                        }
                    }, {
                        withContext(Dispatchers.Main) {
                            cancelAuth=null
                            withTimeout(170000) { foreground.await() }
                        }
                    })
                }
            } finally { stopService(service) }
            refreshModels()
        }
    }
    private suspend fun refreshModels() {
        models = withContext(Dispatchers.IO) { api.models() }
        selected = models.firstOrNull { it.slug==prefs.getString("model","") } ?: Phone.fastest(models)
        picker.text = selected?.displayName?.take(20)?.plus("  ▾") ?: "Fast  ▾"
        if(selected==null) toast("No eligible models on this account")
    }
    private fun loadModels() = task { refreshModels() }
    private fun choose() {
        val items = models.map { (if (it==selected) "✓  " else "")+it.displayName }.toMutableList()
        if(login.signedIn) items.add("Refresh models")
        items.add("SkyDive")
        AlertDialog.Builder(this).setTitle("Fast").setItems(items.toTypedArray()) { _,i ->
            when {
                i<models.size -> {
                    selected=models[i]
                    prefs.edit().putString("model",models[i].slug).apply()
                    picker.text=models[i].displayName.take(20)+"  ▾"
                }
                i==items.lastIndex -> legacy()
                else -> loadModels()
            }
        }.show()
    }
    private fun options() {
        val popup=PopupMenu(this,menu)
        fun item(label: String, run: () -> Unit) { popup.menu.add(label).setOnMenuItemClickListener { run(); true } }
        item("SkyDive") { legacy() }
        if(login.signedIn) {
            item("Clear memory") { prefs.edit().remove("history").apply() }
            item("ChatGPT usage") { startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://chatgpt.com/#settings/Usage"))) }
            item("Sign out of Fast") {
                task {
                    val revoked=withContext(Dispatchers.IO) { login.signOut() }
                    if(!revoked) toast("Signed out locally. Remote revocation unconfirmed.")
                    prefs.edit().clear().apply()
                    models=emptyList()
                    selected=null
                    picker.text="Fast  ▾"
                }
            }
        }
        popup.show()
    }
}
