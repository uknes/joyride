package inc.`fun`.joyride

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
    private var tts: TextToSpeech? = null
    private var speechReady = false
    private lateinit var avatar: ImageView
    private lateinit var transcript: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var send: Button
    private lateinit var mic: Button
    private lateinit var connect: Button
    private lateinit var picker: Button
    private lateinit var menu: Button
    private lateinit var bar: LinearLayout
    private var history = JSONArray()
    private val red = 0xffff526f.toInt()
    private val dark = 0xff221d29.toInt()
    private val voice = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        render()
        val words = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (result.resultCode==RESULT_OK && !words.isNullOrBlank() && job?.isActive!=true) {
            input.setText(words)
            submit(true)
        }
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
        history = runCatching { JSONArray(prefs.getString("history","[]")) }.getOrDefault(JSONArray())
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
        avatar = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.capri_neutral)
            contentDescription = "Capri"
        }
        root.addView(avatar,LinearLayout.LayoutParams(MATCH_PARENT,0,1f))
        transcript = TextView(this).apply {
            setTextColor(0xfff8eff3.toInt())
            textSize=17f
            setLineSpacing(dp(3).toFloat(),1f)
            setPadding(dp(12),dp(8),dp(12),dp(16))
            setTextIsSelectable(true)
        }
        scroll = ScrollView(this).apply { addView(transcript,MATCH_PARENT,WRAP_CONTENT) }
        root.addView(scroll,LinearLayout.LayoutParams(MATCH_PARENT,0,.8f))
        connect = button("Continue with ChatGPT","Sign in with ChatGPT",0xffbd2349.toInt()) { authorize() }
        root.addView(connect,MATCH_PARENT,dp(56))
        bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background=shape(dark); setPadding(dp(4),dp(4),dp(4),dp(4)) }
        input = EditText(this).apply {
            hint = "Ask Capri"
            setHintTextColor(0xffc3b9ca.toInt())
            setTextColor(Color.WHITE)
            background = null
            textSize = 17f
            setSingleLine()
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _,_,_ -> if(job?.isActive!=true) submit(false); true }
        }
        mic = button("","Voice input") { listen() }.apply {
            val icon = getDrawable(android.R.drawable.ic_btn_speak_now)!!.mutate()
            icon.setTint(Color.WHITE)
            icon.setBounds(0,0,dp(24),dp(24))
            setCompoundDrawables(icon,null,null,null)
        }
        send = button("↑","Send",0xffbd2349.toInt()) {
            if (job?.isActive==true) cancel() else submit(false)
        }
        bar.addView(mic,dp(48),dp(48))
        bar.addView(input,LinearLayout.LayoutParams(0,dp(48),1f))
        bar.addView(send,dp(48),dp(48))
        root.addView(bar,MATCH_PARENT,WRAP_CONTENT)
        setContentView(root)
        render()
        if (login.signedIn) loadModels()
    }
    override fun onResume() {
        super.onResume()
        foreground.complete(Unit)
    }
    override fun onPause() {
        foreground = CompletableDeferred()
        super.onPause()
    }
    override fun onDestroy() {
        cancelAuth?.invoke()
        scope.cancel()
        tts?.shutdown()
        super.onDestroy()
    }
    private fun render() {
        val signed = login.signedIn
        val pending = job?.isActive==true
        connect.visibility = if(signed) View.GONE else View.VISIBLE
        connect.text = if (pending) "Cancel sign-in" else "Continue with ChatGPT"
        bar.visibility = if(signed) View.VISIBLE else View.GONE
        menu.isEnabled = !pending
        picker.isEnabled = !pending
        mic.isEnabled = !pending
        input.isEnabled = !pending
        send.text = if(pending) "■" else "↑"
        send.contentDescription = if(pending) "Stop" else "Send"
        avatar.setImageResource(if (pending) R.drawable.capri_thinking else if(history.length()>0) R.drawable.capri_happy else R.drawable.capri_neutral)
        showText("")
    }
    private fun showText(partial: String) {
        val words = buildString {
            for(i in 0 until history.length()) {
                val msg = history.getJSONObject(i)
                if(msg.getString("role")=="user") append("›  ")
                append(msg.getString("content")).append("\n\n")
            }
            append(partial)
        }.trimEnd()
        transcript.text=words
        scroll.visibility=if(words.isBlank()) View.GONE else View.VISIBLE
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }
    private fun cancel() {
        cancelAuth?.invoke()
        job?.cancel()
        api.cancel()
        tts?.stop()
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
        if(job?.isActive==true) { cancel(); return }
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
            item("New chat") { history=JSONArray(); prefs.edit().remove("history").apply(); render() }
            item("ChatGPT usage") { startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://chatgpt.com/#settings/Usage"))) }
            item("Sign out of Fast") {
                task {
                    val revoked=withContext(Dispatchers.IO) { login.signOut() }
                    if(!revoked) toast("Signed out locally. Remote revocation unconfirmed.")
                    prefs.edit().clear().apply()
                    models=emptyList()
                    selected=null
                    history=JSONArray()
                    picker.text="Fast  ▾"
                }
            }
        }
        popup.show()
    }
    private fun listen() {
        tts?.stop()
        if(tts==null) tts=TextToSpeech(this) { speechReady=it==TextToSpeech.SUCCESS }
        avatar.setImageResource(R.drawable.capri_attentive)
        runCatching { voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE,Locale.getDefault().toLanguageTag())) }
            .onFailure { render(); toast("Speech recognition unavailable") }
    }
    private fun submit(byVoice: Boolean) {
        val words=input.text.toString().trim()
        if(words.isEmpty() || job?.isActive==true) return
        tts?.stop()
        task {
            if(selected==null) refreshModels()
            val model=selected ?: return@task
            val messages=JSONArray(history.toString())
            messages.put(JSONObject().put("role","user").put("content",words))
            val out=StringBuilder()
            val reply=withContext(Dispatchers.IO) {
                api.respond(model.slug,messages) { delta ->
                    ensureActive()
                    out.append(delta)
                    if (!out.toString().trimStart().startsWith("{")) {
                        val part=out.toString()
                        launch(Dispatchers.Main) { showText("›  "+words+"\n\n"+part) }
                    }
                }
            }
            require(reply.isNotBlank())
            val cmd=Phone.parse(reply)
            val answer=cmd?.let { "Requested · "+it.label } ?: reply
            messages.put(JSONObject().put("role","assistant").put("content",answer))
            while(messages.length()>24) messages.remove(0)
            history=messages
            prefs.edit().putString("history",history.toString()).apply()
            input.text.clear()
            if(cmd!=null) {
                if(hasWindowFocus()) Phone.offer(this,cmd) else toast("Return to Capri and repeat the command")
            } else if(byVoice && speechReady && hasWindowFocus()) tts?.speak(answer.take(3900),TextToSpeech.QUEUE_FLUSH,null,"capri")
        }
    }
}
