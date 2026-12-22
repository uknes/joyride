package inc.`fun`.joyride

import android.accessibilityservice.AccessibilityService
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.*
import android.os.*
import android.speech.*
import android.util.Base64
import android.view.*
import android.widget.*
import inc.`fun`.joyride.plan.*
import inc.`fun`.joyride.skydive.*
import kotlinx.coroutines.*
import org.json.*
import java.io.ByteArrayOutputStream
import java.util.Locale

/** A foreground voice session independent of SkyDive, with a user-visible floating control. */
class FastSession : Service() {
    companion object {
        private val current = kotlinx.coroutines.flow.MutableStateFlow<FastSession?>(null)
        val session: kotlinx.coroutines.flow.StateFlow<FastSession?> = current
        val active get() = current.value
        private const val STOP="capri.stop"
        private const val TOGGLE="capri.toggle"
    }
    private val scope=MainScope()
    private val prefs by lazy { getSharedPreferences("fast",MODE_PRIVATE) }
    private val api by lazy { PlanResponses(PlanLogin(applicationContext)::current) }
    private var model=""
    private var controls:SkydiveOverlays?=null
    private var pet:CapriPet?=null
    private var speech:SpeechRecognizer?=null
    private var continuous=false
    private var listening=false
    private var recognitionErrors=0
    private var preferOnDevice=true
    private var injectedUntil=0L
    private var stopped=false
    private var turn:Job?=null
    private var history=JSONArray()
    private var receiverRegistered=false
    private val screenOff=object: BroadcastReceiver() {
        override fun onReceive(context:Context?,intent:Intent?) { end() }
    }
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?, flags:Int,startId:Int):Int {
        if(intent?.action==STOP) { end(); return START_NOT_STICKY }
        if(active===this) {
            if(intent?.action==TOGGLE) {
                if(continuous || listening || turn?.isActive==true) pause()
                else { continuous=true;pet?.setPaused(false);beginListening() }
            }
            return START_NOT_STICKY
        }
        val service=SkydiveWindows.instance
        model=intent?.getStringExtra("model").orEmpty()
        if(service==null || model.isBlank() || SkydiveForeground.active!=null) { stopSelf(); return START_NOT_STICKY }
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("capri_fast","Capri session",NotificationManager.IMPORTANCE_LOW))
        val stop=PendingIntent.getService(this,11,Intent(this,FastSession::class.java).setAction(STOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val toggle=PendingIntent.getService(this,13,Intent(this,FastSession::class.java).setAction(TOGGLE),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            startForeground(19,Notification.Builder(this,"capri_fast")
                .setSmallIcon(R.drawable.notification_cursor).setContentTitle("Capri")
                .setContentText("Tap to stop sharing and control").setContentIntent(stop).setOngoing(true)
                .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,R.drawable.notification_cursor),"Pause / resume",toggle).build())
                .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,R.drawable.notification_cursor),"End",stop).build()).build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            current.value=this
            registerReceiver(screenOff,IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED)
            receiverRegistered=true
            StartWidget.refresh(this)
            android.service.quicksettings.TileService.requestListeningState(this,ComponentName(this,StartTile::class.java))
            history=runCatching { JSONArray(prefs.getString("history","[]")) }.getOrDefault(JSONArray())
            attach(service)
            MainActivity.update("")
            check(service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            continuous=true
            scope.launch { delay(300); if(continuous) beginListening() }
        } catch(e:Exception) { Toast.makeText(this,"Capri session could not start",Toast.LENGTH_LONG).show(); end() }
        return START_NOT_STICKY
    }
    private fun attach(service:SkydiveWindows) {
        service.dismissEndAlert()
        controls=SkydiveOverlays(service,5000L,fast=true)
        pet=controls?.pet
    }
    private fun setState(label:String,phase:AnimatedCapri.Phase) {
        if(stopped)return
        pet?.phase=phase
    }
    private fun unlocked():Boolean = !getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
        getSystemService(PowerManager::class.java).isInteractive && SkydiveWindows.instance!=null
    internal fun screenCheck() { if(!unlocked()) end() }
    internal fun userTouchedScreen() {
        if(turn?.isActive==true && SystemClock.uptimeMillis()>injectedUntil) {
            turn?.cancel();turn=null;api.cancel()
            if(continuous) scope.launch { delay(350);if(continuous)beginListening() }
        }
    }
    private fun beginListening() {
        if(stopped || listening || turn?.isActive==true) return
        if(!unlocked()) { end(); return }
        if(!SpeechRecognizer.isRecognitionAvailable(this)) { continuous=false;pet?.setPaused(true);controls?.announce("Microphone unavailable");return }
        try {
            pet?.setPaused(false)
            speech?.destroy()
            val local=preferOnDevice && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
            val recognizer=if(local) SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else SpeechRecognizer.createSpeechRecognizer(this)
            speech=recognizer
            recognizer.setRecognitionListener(object:RecognitionListener {
                override fun onReadyForSpeech(params:Bundle?) { if(speech===recognizer) setState("Listening",AnimatedCapri.Phase.LISTENING) }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB:Float) {}
                override fun onBufferReceived(buffer:ByteArray?) {}
                override fun onEndOfSpeech() { if(speech===recognizer) setState("Processing",AnimatedCapri.Phase.THINKING) }
                override fun onError(error:Int) {
                    if(speech!==recognizer) return
                    listening=false
                    if(local && continuous && error in setOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,SpeechRecognizer.ERROR_CLIENT,SpeechRecognizer.ERROR_SERVER)) {
                        preferOnDevice=false
                        scope.launch { delay(100); if(continuous && speech===recognizer) beginListening() }
                        return
                    }
                    if(continuous && (error in setOf(SpeechRecognizer.ERROR_NO_MATCH,SpeechRecognizer.ERROR_SPEECH_TIMEOUT) ||
                        (error in setOf(SpeechRecognizer.ERROR_RECOGNIZER_BUSY,SpeechRecognizer.ERROR_NETWORK,SpeechRecognizer.ERROR_NETWORK_TIMEOUT,SpeechRecognizer.ERROR_AUDIO) && ++recognitionErrors<4))) {
                        scope.launch { delay(if(error in setOf(SpeechRecognizer.ERROR_NO_MATCH,SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) 180 else 700); if(continuous && speech===recognizer) beginListening() }
                    } else { continuous=false;pet?.setPaused(true);controls?.announce("Microphone unavailable") }
                }
                override fun onResults(results:Bundle?) {
                    if(speech!==recognizer) return
                    listening=false
                    recognitionErrors=0
                    val text=DirectVoice.normalize(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
                    if(text.isBlank()) { resumeListening();return }
                    val screen=DirectVoice.visualRequest(text)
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
        } catch(e:Exception) { pause();controls?.announce("Microphone unavailable") }
    }
    private fun pause() {
        continuous=false;listening=false;pet?.setPaused(true)
        val old=speech;speech=null;old?.destroy()
        turn?.cancel();turn=null;api.cancel()
        setState("Capri",AnimatedCapri.Phase.IDLE)
    }
    private fun resumeListening() {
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
            val callback=object:AccessibilityService.TakeScreenshotCallback {
                override fun onFailure(errorCode:Int) { signal.complete(null) }
                override fun onSuccess(result:AccessibilityService.ScreenshotResult) {
                    val buffer=result.hardwareBuffer
                    val bitmap=try { Bitmap.wrapHardwareBuffer(buffer,result.colorSpace)?.copy(Bitmap.Config.ARGB_8888,false) } catch(_:Exception) { null } finally { buffer.close() }
                    if(!signal.complete(bitmap)) bitmap?.recycle()
                }
            }
            if(Build.VERSION.SDK_INT>=34) service.takeScreenshotOfWindow(target.id,mainExecutor,callback) else service.takeScreenshot(Display.DEFAULT_DISPLAY,mainExecutor,callback)
            val bmp=withTimeoutOrNull(1300) { signal.await() } ?: return null
            try {
                if(!unlocked() || service.target()?.let { it.id==target.id && it.app==target.app }!=true) return null
                return withContext(Dispatchers.Default) {
                    val ratio=minOf(1f,768f/maxOf(bmp.width,bmp.height))
                    val scaled=Bitmap.createScaledBitmap(bmp,(bmp.width*ratio).toInt().coerceAtLeast(1),(bmp.height*ratio).toInt().coerceAtLeast(1),true)
                    try { ByteArrayOutputStream().use { out -> scaled.compress(Bitmap.CompressFormat.JPEG,62,out); "data:image/jpeg;base64,"+Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP) } }
                    finally { if(scaled!==bmp) scaled.recycle() }
                }
            } finally { bmp.recycle() }
        } finally { signal.cancel() }
    }
    private suspend fun request(input:JSONArray,fallback:JSONObject?):String = withContext(Dispatchers.IO) {
        try { api.respond(model,input) {} }
        catch(e:PlanResponses.HttpError) {
            if(e.status!=400 || fallback==null)throw e
            input.put(input.length()-1,fallback)
            api.respond(model,input) {}
        }
    }
    private fun showResult(reply:String) {
        if(!stopped && reply.isNotBlank() && reply!="Done.") controls?.announce(reply.take(400))
        resumeListening()
    }

    private suspend fun execute(cmd:Phone.Command,words:String,expected:FastNavigator.Screen?,local:Boolean):Boolean {
        if(!unlocked() || stopped || !DirectSafety.mayExecute(cmd,words)) return false
        return runCatching {
            if(cmd.action in setOf("tap","back","scroll","type")) {
                if(cmd.action=="back" && local) SkydiveWindows.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)==true
                else if(!local && expected==null) false else FastNavigator.execute(cmd,words,expected,point={bounds->pet?.pointAt(bounds); controls?.point(bounds.exactCenterX(),bounds.exactCenterY(),true)},inject={active->injectedUntil=SystemClock.uptimeMillis()+if(active)900L else 80L})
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
                    var observed=FastNavigator.observe()
                    val input=JSONArray()
                    for(i in maxOf(0,history.length()-12) until history.length()) input.put(history.get(i))
                    val image=screenshot()
                    if(screen && image==null) { showResult("I cannot view this protected or unavailable screen.");return@launch }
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
                        val fallback=if(image!=null && step==0)JSONObject().put("role","user").put("content",words+context) else null
                        val reply=request(input,fallback)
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
                        if(cmd.action !in setOf("open","tap","scroll","back","type") ||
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
                showResult(answer)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                showResult(when((e as? PlanResponses.HttpError)?.status) {
                    401->"Reconnect ChatGPT.";403->"Model access denied.";429->"Plan limit reached.";else->"Request failed."
                })
            } finally { if(turn===coroutineContext[Job]) turn=null }
        }
    }
    fun end() { if(!stopped) { stopped=true; pause(); SkydiveWindows.instance?.cancelFastAction(); stopSelf() } }
    override fun onDestroy() {
        stopped=true;pause();scope.cancel()
        runCatching { controls?.close() };controls=null;pet=null
        if(receiverRegistered) unregisterReceiver(screenOff)
        if(active===this) {
            current.value=null
            MainActivity.update("")
            StartWidget.refresh(this)
            android.service.quicksettings.TileService.requestListeningState(this,ComponentName(this,StartTile::class.java))
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
