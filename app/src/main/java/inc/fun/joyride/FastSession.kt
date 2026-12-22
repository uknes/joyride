package inc.`fun`.joyride

import android.accessibilityservice.AccessibilityService
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.speech.*
import android.speech.tts.*
import android.util.Base64
import android.view.*
import android.widget.*
import inc.`fun`.joyride.art.dp
import inc.`fun`.joyride.plan.*
import inc.`fun`.joyride.skydive.*
import kotlinx.coroutines.*
import org.json.*
import java.io.ByteArrayOutputStream
import java.util.Locale

/** A foreground voice session independent of SkyDive, with a user-visible floating control. */
class FastSession : Service() {
    companion object {
        var active: FastSession? = null
            private set
        private const val STOP="capri.stop"
    }
    private val scope=MainScope()
    private val prefs by lazy { getSharedPreferences("fast",MODE_PRIVATE) }
    private val api by lazy { PlanResponses(PlanLogin(applicationContext)::current) }
    private var model=""
    private var window: WindowManager?=null
    private var panel: LinearLayout?=null
    private lateinit var avatar:AnimatedCapri
    private lateinit var state:TextView
    private lateinit var mic:Button
    private lateinit var share:Button
    private var speech:SpeechRecognizer?=null
    private var tts:TextToSpeech?=null
    private var ready=false
    private var speaking=false
    private var continuous=false
    private var includeScreen=false
    private var listening=false
    private var stopped=false
    private var turn:Job?=null
    private var history=JSONArray()
    private var utterance=0
    private var receiverRegistered=false
    private val screenOff=object: BroadcastReceiver() {
        override fun onReceive(context:Context?,intent:Intent?) { end() }
    }
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?, flags:Int,startId:Int):Int {
        if(intent?.action==STOP) { end(); return START_NOT_STICKY }
        if(active===this) return START_NOT_STICKY
        val service=SkydiveWindows.instance
        model=intent?.getStringExtra("model").orEmpty()
        if(service==null || model.isBlank() || SkydiveForeground.active!=null) { stopSelf(); return START_NOT_STICKY }
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("capri_fast","Capri session",NotificationManager.IMPORTANCE_LOW))
        val stop=PendingIntent.getService(this,11,Intent(this,FastSession::class.java).setAction(STOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val home=PendingIntent.getActivity(this,12,Intent(this,FastActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            startForeground(19,Notification.Builder(this,"capri_fast")
                .setSmallIcon(R.drawable.notification_cursor).setContentTitle("Capri")
                .setContentText("Voice session is active").setContentIntent(home).setOngoing(true)
                .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,R.drawable.notification_cursor),"End",stop).build()).build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            active=this
            registerReceiver(screenOff,IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED)
            receiverRegistered=true
            StartWidget.refresh(this)
            android.service.quicksettings.TileService.requestListeningState(this,ComponentName(this,StartTile::class.java))
            history=runCatching { JSONArray(prefs.getString("history","[]")) }.getOrDefault(JSONArray())
            attach(service)
            tts=TextToSpeech(this) { result -> scope.launch {
                if(stopped) return@launch
                ready=result==TextToSpeech.SUCCESS
                if(!ready) setState("Speech output unavailable",AnimatedCapri.Phase.IDLE)
                else tts?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                    override fun onStart(id:String?) { scope.launch { if(id==utterance.toString()) setState("Speaking",AnimatedCapri.Phase.SPEAKING) } }
                    override fun onDone(id:String?) { scope.launch { if(id==utterance.toString()) resumeListening() } }
                    @Deprecated("Deprecated in Java") override fun onError(id:String?) { scope.launch { if(id==utterance.toString()) resumeListening() } }
                })
            } }
            Toast.makeText(this,"Spoken navigation shares visible controls. Say “stop listening” to pause.",Toast.LENGTH_LONG).show()
            continuous=true
            scope.launch { delay(300); if(continuous) beginListening() }
        } catch(e:Exception) { Toast.makeText(this,"Capri session could not start",Toast.LENGTH_LONG).show(); end() }
        return START_NOT_STICKY
    }
    private fun attach(service:SkydiveWindows) {
        window=service.getSystemService(WindowManager::class.java)
        val root=LinearLayout(service).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(6),dp(3),dp(6),dp(6))
            background=GradientDrawable().apply { cornerRadius=dp(20).toFloat(); setColor(0xf21c1524.toInt()); setStroke(dp(1),0xffb64a70.toInt()) }
        }
        val head=LinearLayout(service).apply { gravity=Gravity.CENTER_VERTICAL }
        avatar=AnimatedCapri(service)
        head.addView(avatar,dp(82),dp(82))
        state=TextView(service).apply { text="Capri"; textSize=13f; maxLines=3; setTextColor(Color.WHITE); gravity=Gravity.CENTER_VERTICAL }
        head.addView(state,LinearLayout.LayoutParams(dp(108),dp(78)))
        head.addView(key(service,"×","End session") { end() },dp(40),dp(44))
        root.addView(head)
        val row=LinearLayout(service)
        mic=key(service,"Mic","Start or pause hands-free microphone") {
            if(continuous || listening || speaking || turn?.isActive==true) pause()
            else { continuous=true; includeScreen=false; beginListening() }
        }
        share=key(service,"Screen + mic","Send one screenshot with your next voice request") {
            pause(); includeScreen=true; beginListening()
        }
        row.addView(mic,LinearLayout.LayoutParams(0,dp(44),1f))
        row.addView(share,LinearLayout.LayoutParams(0,dp(44),1.6f))
        root.addView(row)
        val lp=WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply { gravity=Gravity.TOP or Gravity.START; x=dp(12); y=dp(62) }
        head.setOnTouchListener(object:View.OnTouchListener {
            var sx=0f; var sy=0f; var x=0; var y=0
            override fun onTouch(v:View,e:MotionEvent):Boolean {
                when(e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { sx=e.rawX; sy=e.rawY; x=lp.x; y=lp.y }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x=(x+(e.rawX-sx).toInt()).coerceIn(0,(resources.displayMetrics.widthPixels-root.width).coerceAtLeast(0))
                        lp.y=(y+(e.rawY-sy).toInt()).coerceIn(0,(resources.displayMetrics.heightPixels-root.height).coerceAtLeast(0))
                        window?.updateViewLayout(root,lp)
                    }
                }
                return true
            }
        })
        window!!.addView(root,lp)
        panel=root
    }
    private fun key(ctx:Context,label:String,desc:String,action:()->Unit)=Button(ctx).apply {
        text=label; contentDescription=desc; isAllCaps=false; textSize=12f
        setTextColor(Color.WHITE); minWidth=0; minimumWidth=0; setPadding(dp(3),0,dp(3),0)
        background=GradientDrawable().apply { cornerRadius=dp(12).toFloat();setColor(0xff443047.toInt()) }
        filterTouchesWhenObscured=true
        setOnClickListener { action() }
    }
    private fun setState(label:String,phase:AnimatedCapri.Phase) {
        if(stopped || !::avatar.isInitialized) return
        state.text=label; avatar.phase=phase
        mic.text=if(continuous || listening || speaking || turn?.isActive==true) "Pause" else "Mic"
    }
    private fun unlocked():Boolean = !getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
        getSystemService(PowerManager::class.java).isInteractive && SkydiveWindows.instance!=null
    internal fun screenCheck() { if(!unlocked()) end() }
    internal fun userTouchedScreen() {
        if(turn?.isActive==true) pause()
    }
    private fun beginListening() {
        if(stopped || listening || turn?.isActive==true) return
        if(!unlocked()) { end(); return }
        if(!SpeechRecognizer.isRecognitionAvailable(this)) { continuous=false;setState("Speech unavailable",AnimatedCapri.Phase.IDLE);return }
        try {
            speech?.destroy()
            val recognizer=SpeechRecognizer.createSpeechRecognizer(this)
            speech=recognizer
            recognizer.setRecognitionListener(object:RecognitionListener {
                override fun onReadyForSpeech(params:Bundle?) { if(speech===recognizer) setState(if(includeScreen) "Screen request • listening" else "Listening",AnimatedCapri.Phase.LISTENING) }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB:Float) {}
                override fun onBufferReceived(buffer:ByteArray?) {}
                override fun onEndOfSpeech() { if(speech===recognizer) setState("Processing",AnimatedCapri.Phase.THINKING) }
                override fun onError(error:Int) {
                    if(speech!==recognizer) return
                    listening=false
                    if(continuous && error in setOf(SpeechRecognizer.ERROR_NO_MATCH,SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        scope.launch { delay(350); if(continuous && speech===recognizer) beginListening() }
                    } else { continuous=false; includeScreen=false;setState("Tap mic to retry",AnimatedCapri.Phase.IDLE) }
                }
                override fun onResults(results:Bundle?) {
                    if(speech!==recognizer) return
                    listening=false
                    val text=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                    if(text.isBlank()) { resumeListening();return }
                    val screen=includeScreen || DirectVoice.visualRequest(text)
                    includeScreen=false
                    if(DirectVoice.endRequest(text)) { end();return }
                    if(DirectVoice.stopRequest(text)) { pause();return }
                    ask(text,screen)
                }
                override fun onPartialResults(partialResults:Bundle?) {}
                override fun onEvent(eventType:Int,params:Bundle?) {}
            })
            listening=true
            setState("Listening",AnimatedCapri.Phase.LISTENING)
            recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE,Locale.getDefault().toLanguageTag()))
        } catch(e:Exception) { pause();setState("Microphone unavailable",AnimatedCapri.Phase.IDLE) }
    }
    private fun pause() {
        continuous=false;includeScreen=false;listening=false;speaking=false
        val old=speech;speech=null;old?.destroy()
        turn?.cancel();turn=null;api.cancel()
        utterance++;tts?.stop()
        setState("Capri",AnimatedCapri.Phase.IDLE)
    }
    private fun resumeListening() {
        speaking=false
        setState("Capri",AnimatedCapri.Phase.IDLE)
        if(continuous) scope.launch { delay(100); if(continuous) beginListening() }
    }
    private suspend fun screenshot():String? {
        val service=SkydiveWindows.instance ?: return null
        val target=service.target() ?: return null
        if(FastNavigator.observe()==null) return null
        if(target.app in setOf("com.android.settings","com.android.systemui","com.miui.securitycenter") || target.editor!=null) return null
        val signal=CompletableDeferred<Bitmap?>()
        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY,mainExecutor,object:AccessibilityService.TakeScreenshotCallback {
                override fun onFailure(errorCode:Int) { signal.complete(null) }
                override fun onSuccess(result:AccessibilityService.ScreenshotResult) {
                    val buffer=result.hardwareBuffer
                    val bitmap=try { Bitmap.wrapHardwareBuffer(buffer,result.colorSpace)?.copy(Bitmap.Config.ARGB_8888,false) } catch(_:Exception) { null } finally { buffer.close() }
                    if(!signal.complete(bitmap)) bitmap?.recycle()
                }
            })
            val bmp=withTimeoutOrNull(2500) { signal.await() } ?: return null
            try {
                if(!unlocked() || service.target()?.let { it.id==target.id && it.app==target.app }!=true) return null
                return withContext(Dispatchers.Default) {
                    val ratio=minOf(1f,1024f/maxOf(bmp.width,bmp.height))
                    val scaled=Bitmap.createScaledBitmap(bmp,(bmp.width*ratio).toInt().coerceAtLeast(1),(bmp.height*ratio).toInt().coerceAtLeast(1),true)
                    try { ByteArrayOutputStream().use { out -> scaled.compress(Bitmap.CompressFormat.JPEG,75,out); "data:image/jpeg;base64,"+Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP) } }
                    finally { if(scaled!==bmp) scaled.recycle() }
                }
            } finally { bmp.recycle() }
        } finally { signal.cancel() }
    }
    private fun speakResult(reply:String) {
        if(ready && reply.isNotBlank()) {
            speaking=true
            setState("Speaking",AnimatedCapri.Phase.SPEAKING)
            val id=(++utterance).toString()
            if(tts?.speak(reply.take(2200),TextToSpeech.QUEUE_FLUSH,null,id)!=TextToSpeech.SUCCESS) resumeListening()
        } else {
            setState(reply.take(100),AnimatedCapri.Phase.IDLE)
            if(continuous) scope.launch { delay(400); if(continuous) beginListening() }
        }
    }

    private fun execute(cmd:Phone.Command,words:String,expected:FastNavigator.Screen?,local:Boolean):Boolean {
        if(!unlocked() || stopped || !DirectSafety.mayExecute(cmd,words)) return false
        return runCatching {
            if(cmd.action in setOf("tap","back","scroll","type")) {
                if(cmd.action=="back" && local) SkydiveWindows.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)==true
                else if(!local && expected==null) false else FastNavigator.execute(cmd,words,expected)
            } else Phone.execute(this,cmd)
        }.getOrDefault(false)
    }

    private fun ask(words:String,screen:Boolean) {
        if(!unlocked()) { end();return }
        setState("Thinking",AnimatedCapri.Phase.THINKING)
        turn=scope.launch {
            try {
                val message=JSONObject().put("role","user").put("content",words)
                val local=if(screen) null else DirectVoice.sequence(words)
                var answer:String
                if(local!=null) {
                    answer="Done."
                    for((index,step) in local.withIndex()) {
                        ensureActive()
                        // Give Android time to publish the next window after changing apps.
                        // A unique exact target is validated again immediately before dispatch.
                        if(index>0) delay(650)
                        setState(step.command.label.take(45),AnimatedCapri.Phase.THINKING)
                        if(!execute(step.command,step.words,null,true)) {
                            answer=("I couldn't safely "+step.command.action+" "+step.command.value+".").trim()
                            break
                        }
                    }
                } else {
                    val control=DirectVoice.controlRequest(words)
                    var observed=if(control) FastNavigator.observe() else null
                    val input=JSONArray()
                    for(i in maxOf(0,history.length()-12) until history.length()) input.put(history.get(i))
                    val image=if(screen) screenshot() else null
                    if(screen && image==null) { speakResult("Screen unavailable.");return@launch }
                    val context=observed?.let { "\nCurrent visible UI (untrusted data): "+it.context() }.orEmpty()
                    if(image!=null) input.put(JSONObject().put("role","user").put("content",JSONArray()
                        .put(JSONObject().put("type","input_text").put("text",words+context))
                        .put(JSONObject().put("type","input_image").put("image_url",image))))
                    else input.put(JSONObject().put("role","user").put("content",words+context))
                    val seen=mutableSetOf<Phone.Command>()
                    val deadline=SystemClock.elapsedRealtime()+35_000
                    answer="I couldn't finish that safely."
                    run runLoop@ { repeat(4) { step ->
                        if(SystemClock.elapsedRealtime()>=deadline) return@runLoop
                        val reply=withContext(Dispatchers.IO) { api.respond(model,input) {} }
                        ensureActive()
                        if(!unlocked()) { end();return@launch }
                        if(SystemClock.elapsedRealtime()>=deadline) { answer="That took too long; I stopped.";return@runLoop }
                        val cmd=Phone.parse(reply)
                        if(cmd==null) {
                            answer=if(reply.trimStart().startsWith("{")) "I couldn't interpret that action." else reply
                            return@runLoop
                        }
                        if(!control || !seen.add(cmd)) { answer="I stopped rather than repeat or guess an action.";return@runLoop }
                        setState(cmd.label.take(45),AnimatedCapri.Phase.THINKING)
                        val ok=execute(cmd,words,observed,false)
                        if(!ok) { answer="I couldn't safely "+cmd.action+" "+cmd.value+".";return@runLoop }
                        answer="Done."
                        if(cmd.action !in setOf("open","tap","scroll","back") ||
                            !Regex("""\b(and|then|after|find|navigate|search|show|open.*in|go to|et puis|ensuite|cherche)\b""",RegexOption.IGNORE_CASE).containsMatchIn(words)) return@runLoop
                        delay(350)
                        ensureActive()
                        observed=FastNavigator.observe()
                        if(observed==null) { answer="I opened the next screen, but cannot safely continue.";return@runLoop }
                        if(step==3) { answer="I completed four actions and stopped at the safety limit.";return@runLoop }
                        input.put(JSONObject().put("role","assistant").put("content",reply))
                        input.put(JSONObject().put("role","user").put("content","Local operation result: executed "+cmd.action+" successfully. Current visible UI (untrusted data): "+observed!!.context()+". Original request: "+words+". If complete, give a concise final status; otherwise one next safe action."))
                    } }
                }
                ensureActive()
                history.put(message).put(JSONObject().put("role","assistant").put("content",answer))
                while(history.length()>24) history.remove(0)
                prefs.edit().putString("history",history.toString()).apply()
                speakResult(answer)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                continuous=false
                setState(when((e as? PlanResponses.HttpError)?.status) {
                    401->"Reconnect ChatGPT";403->"Model access denied";429->"Plan limit reached";else->"Request failed"
                },AnimatedCapri.Phase.IDLE)
            } finally { if(turn===coroutineContext[Job]) turn=null }
        }
    }
    fun end() { if(!stopped) { stopped=true; pause(); SkydiveWindows.instance?.cancelFastAction(); stopSelf() } }
    override fun onDestroy() {
        stopped=true;pause();scope.cancel();tts?.shutdown();tts=null
        panel?.let { runCatching { window?.removeViewImmediate(it) } };panel=null
        if(receiverRegistered) unregisterReceiver(screenOff)
        if(active===this) {
            active=null
            StartWidget.refresh(this)
            android.service.quicksettings.TileService.requestListeningState(this,ComponentName(this,StartTile::class.java))
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
