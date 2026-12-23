package inc.`fun`.joyride

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import inc.`fun`.joyride.plan.FastNavigator
import kotlin.math.*

/** Transparent pet layer. Positions are real screen coordinates, never touch targets by themselves. */
internal class CapriPet(context:Context, private val launcher:Boolean = false):View(context) {
    private data class Pose(val image:Int,val anchorX:Float,val anchorY:Float)
    private val ground=Pose(R.drawable.capri_neutral,627f,1166f)
    private val sit=Pose(R.drawable.capri_pose_sit_edge,599f,773f)
    private val floor=Pose(R.drawable.capri_pose_sit_floor,627f,1166f)
    private val crouch=Pose(R.drawable.capri_pose_crouch,627f,1166f)
    private val left=Pose(R.drawable.capri_pose_dock_left,239f,555f)
    private val right=Pose(R.drawable.capri_pose_dock_right,994f,505f)
    private val ceiling=Pose(R.drawable.capri_pose_ceiling,615f,111f)
    private val sleep=Pose(R.drawable.capri_pose_sleep,627f,1166f)
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val cache=mutableMapOf<Int,Bitmap>()
    private var from=PointF()
    private var destination=PointF()
    private var anchor=PointF()
    private var travelStart=0L
    private var travelTime=1L
    private var arrivalPose=ground
    private var pose=ground
    private var lastChoice=0L
    private var actionUntil=0L
    private var phaseSince=SystemClock.uptimeMillis()
    private var step=0
    private var nextChoice=0L
    private var paused=false
    private val d=resources.displayMetrics.density
    private val spriteSize=(if(launcher) 210 else 158)*d
    private val margin=8*d
    var phase=AnimatedCapri.Phase.IDLE
        set(value) {
            if(field!=value) { field=value;phaseSince=SystemClock.uptimeMillis();invalidate() }
        }
    init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
    fun setPaused(value:Boolean) {
        paused=value
        if(value && width>0) move(width*.72f,height-54*d,sleep,450L)
        else nextChoice=0L
        invalidate()
    }
    fun pointAt(bounds:Rect) {
        if(width==0 || height==0) return
        actionUntil=SystemClock.uptimeMillis()+3000
        move(bounds.exactCenterX().coerceIn(spriteSize*.35f,width-spriteSize*.35f),
            bounds.top.toFloat().coerceIn(spriteSize*.65f,height-48*d),sit,180L)
    }
    private fun move(x:Float,y:Float,to:Pose,duration:Long) {
        val now=SystemClock.uptimeMillis()
        from=PointF(anchor.x,anchor.y)
        destination=PointF(x,y)
        arrivalPose=to
        travelStart=now
        travelTime=duration
        lastChoice=now
        invalidate()
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        if(w<=0 || h<=0)return
        anchor=PointF(w*.76f,h-56*d);destination=PointF(anchor.x,anchor.y);from=PointF(anchor.x,anchor.y)
        pose=floor;arrivalPose=floor;travelStart=0L;nextChoice=SystemClock.uptimeMillis()+1200
    }
    private fun choose(now:Long) {
        nextChoice=now+6800+(step%3)*900
        if(paused || now<actionUntil || width<spriteSize || height<spriteSize*1.2f) return
        val minY=spriteSize*.68f
        val maxY=height-70*d
        val minX=spriteSize*.36f
        val maxX=width-minX
        val perches=(if(launcher) emptyList<Rect>() else FastNavigator.perches()).filter{it.top>=minY && it.top<=maxY && it.exactCenterX() in minX..maxX}
        val n=step++
        when {
            perches.isNotEmpty() && n%5!=3 -> {
                val distant=perches.filter{hypot(it.exactCenterX()-anchor.x,it.top-anchor.y)>spriteSize*.58f}
                val targets=if(distant.isNotEmpty())distant else perches
                val target=targets[n%targets.size]
                move(target.exactCenterX(),target.top.toFloat(),sit,650L)
            }
            n%5==0 -> move(width*.76f,height-58*d,floor,550L)
            n%5==1 -> move(2*d,height*.46f,left,610L)
            n%5==2 -> move(width-2*d,height*.57f,right,610L)
            n%5==3 -> move(width*.46f,42*d,ceiling,780L)
            else -> move(width*.28f,height-58*d,crouch,620L)
        }
    }
    private fun bitmap(res:Int)=cache.getOrPut(res){
        BitmapFactory.decodeResource(resources,res,BitmapFactory.Options().apply{inSampleSize=2})
    }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        if(width==0||height==0)return
        val now=SystemClock.uptimeMillis()
        if(now>=nextChoice && now>=actionUntil) choose(now)
        val travel=((now-travelStart).toFloat()/travelTime).coerceIn(0f,1f)
        val t=travel*travel*(3-2*travel)
        val moving=travel<1f
        anchor.set(from.x+(destination.x-from.x)*t,from.y+(destination.y-from.y)*t)
        if(!moving)pose=arrivalPose
        val ms=now-phaseSince
        val display=if(moving)ground else pose
        // Exact authored blink/mouth frames are registered to the standing sprite.
        val res=if(display==ground) when(phase) {
            AnimatedCapri.Phase.SPEAKING -> when(ms%850L){in 0..160->R.drawable.capri_mouth_small;in 161..340->R.drawable.capri_mouth_round;in 341..520->R.drawable.capri_mouth_wide;in 521..680->R.drawable.capri_mouth_round;else->R.drawable.capri_neutral}
            AnimatedCapri.Phase.THINKING -> R.drawable.capri_thinking
            AnimatedCapri.Phase.LISTENING -> if(ms%3400 in 2950..3070)R.drawable.capri_blink_closed else if(ms%3400 in 2850..2949 || ms%3400 in 3071..3180)R.drawable.capri_blink_half else R.drawable.capri_attentive
            else -> if(ms%3400 in 2950..3070)R.drawable.capri_blink_closed else R.drawable.capri_neutral
        } else display.image
        val hop=if(moving)sin(travel*PI).toFloat()*min(28*d,hypot(destination.x-from.x,destination.y-from.y)*.11f) else if(phase==AnimatedCapri.Phase.SPEAKING)sin(ms/140.0).toFloat()*1.8f*d else 0f
        val size=spriteSize
        val x=anchor.x-display.anchorX/1254f*size
        val y=anchor.y-display.anchorY/1254f*size-hop
        // The pose is the UI. Only a small non-interactive status light indicates activity.
        paint.color=Color.WHITE
        paint.alpha=255
        canvas.drawBitmap(bitmap(res),null,RectF(x,y,x+size,y+size),paint)
        if(!paused && !launcher) {
            paint.color=when(phase){AnimatedCapri.Phase.THINKING->0xffffbb63.toInt();AnimatedCapri.Phase.SPEAKING->0xffff567d.toInt();else->0xff80ffc3.toInt()}
            canvas.drawCircle((anchor.x+spriteSize*.29f).coerceIn(margin,width-margin),(y+spriteSize*.19f).coerceIn(margin,height-margin),2.4f*d,paint)
        }
        if(isShown) postInvalidateDelayed(if(moving || phase==AnimatedCapri.Phase.SPEAKING)32 else 100)
    }
}
