package inc.`fun`.joyride

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.*

/** Authored CapriCore microframes, timed according to the registered blink and speech clips. */
internal class AnimatedCapri(context: Context): View(context) {
    enum class Phase { IDLE, LISTENING, THINKING, SPEAKING }
    var phase = Phase.IDLE
        set(value) { if(field!=value) { field=value; since=SystemClock.uptimeMillis(); invalidate() } }
    private var since=SystemClock.uptimeMillis()
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val frames=mutableMapOf<Int,Bitmap>()
    private fun bitmap(id:Int): Bitmap=frames.getOrPut(id) {
        BitmapFactory.decodeResource(resources,id,BitmapFactory.Options().apply { inSampleSize=2 })
    }
    private fun frame(ms:Long, ids:IntArray, times:IntArray):Int {
        var remaining=(ms%times.sum()).toInt()
        for(i in ids.indices) { if(remaining<times[i]) return ids[i]; remaining-=times[i] }
        return ids.last()
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t=SystemClock.uptimeMillis()-since
        val id=when(phase) {
            Phase.IDLE -> frame(t, intArrayOf(R.drawable.capri_neutral,R.drawable.capri_blink_half,R.drawable.capri_blink_closed,R.drawable.capri_blink_half,R.drawable.capri_neutral),intArrayOf(1700,90,120,90,600))
            Phase.LISTENING -> R.drawable.capri_attentive
            Phase.THINKING -> R.drawable.capri_thinking
            Phase.SPEAKING -> frame(t,intArrayOf(R.drawable.capri_neutral,R.drawable.capri_mouth_small,R.drawable.capri_mouth_round,R.drawable.capri_mouth_wide,R.drawable.capri_mouth_round,R.drawable.capri_mouth_small,R.drawable.capri_neutral),intArrayOf(300,110,140,120,140,110,350))
        }
        val size=min(width,height).toFloat()
        val x=width/2f
        val y=height/2f
        val pulse=(sin(t/360.0)*.5+.5).toFloat()
        if(phase!=Phase.IDLE) {
            paint.shader=RadialGradient(x,y,size*.60f,intArrayOf(0x00ff466a,0x33ff466a,0x00ff466a),floatArrayOf(0f,.72f,1f),Shader.TileMode.CLAMP)
            canvas.drawCircle(x,y,size*.60f,paint)
            paint.shader=null
            paint.style=Paint.Style.STROKE
            paint.strokeWidth=resources.displayMetrics.density*1.2f
            paint.color=Color.argb((80+90*pulse).toInt(),255,72,112)
            canvas.drawArc(x-size*.42f,y-size*.42f,x+size*.42f,y+size*.42f,(t%2200)*360f/2200f,90f,false,paint)
            paint.style=Paint.Style.FILL
        }
        paint.color=Color.WHITE
        val b=bitmap(id)
        canvas.drawBitmap(b,null,RectF(x-size/2,y-size/2,x+size/2,y+size/2),paint)
        if(isShown) postInvalidateDelayed(if(phase==Phase.IDLE) 55 else 32)
    }
}
