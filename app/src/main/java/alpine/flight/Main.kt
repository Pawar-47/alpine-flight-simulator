package alpine.flight
import android.app.Activity
import android.os.Bundle
import android.view.*
import android.graphics.*
import android.opengl.GLSurfaceView
import kotlin.math.*

class Main:Activity(){
    lateinit var surface:GLSurfaceView
    val scene=Scene()
    lateinit var hud:Hud
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        surface=GLSurfaceView(this).apply { setEGLContextClientVersion(3); setEGLConfigChooser(8,8,8,8,24,0); setRenderer(scene); keepScreenOn=true }
        setContentView(surface)
        hud=Hud(this)
        addContentView(hud,ViewGroup.LayoutParams(-1,-1))
    }
    override fun onPause(){
        hud.release()
        surface.queueEvent { if(scene.flight.state.isEmpty()) scene.flight.pause(); scene.last=0L }
        surface.onPause(); super.onPause()
    }
    @Suppress("DEPRECATION")
    private fun immersive(){
        window.decorView.systemUiVisibility=(View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        if(android.os.Build.VERSION.SDK_INT>=28)
            window.attributes=window.attributes.apply { layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
    }
    override fun onResume(){ super.onResume(); immersive(); surface.onResume() }
    override fun onWindowFocusChanged(focus:Boolean){ super.onWindowFocusChanged(focus); if(focus) immersive() }
}
class Hud(val host:Main):View(host){
    val ink=Paint(3).apply { textAlign=Paint.Align.CENTER; isFakeBoldText=true }
    private val fingers=mutableMapOf<Int,Int>()
    private var dx=0f; private var dy=0f; private var lift=0
    private val u get()=min(height/100f,width/150f)
    override fun onDraw(c:Canvas){
        c.scale(u,u)
        val w=width/u; val h=height/u; val s=host.scene.info
        fun badge(x:Float,y:Float,r:Float,label:String){
            ink.color=0xAB112339.toInt(); c.drawRoundRect(x-r,y-6,x+r,y+6,3f,3f,ink)
            ink.color=-1; ink.textSize=4f; c.drawText(label,x,y+1.4f,ink)
        }
        badge(18f,11f,11f,"PAUSE"); badge(51f,11f,20f,"${s.speed} KM/H"); badge(w-26,11f,19f,"${s.alt} M")
        if(s.state.isEmpty()){
            ink.color=0x88112339.toInt(); c.drawCircle(24f,h-23,16f,ink)
            ink.color=-1; c.drawCircle(24+dx*11,h-23+dy*11,5f,ink)
            badge(w-19,h-35,12f,"CLIMB"); badge(w-19,h-16,12f,"DOWN")
            val x=w-47
            ink.color=0xAA112339.toInt(); c.drawRoundRect(x-5,h-43,x+5,h-9,5f,5f,ink)
            ink.color=-1; c.drawCircle(x,h-13-26*s.power,4f,ink)
            badge(x,h-51,12f,"THR ${(100*s.power).roundToInt()}%")
        } else {
            c.drawColor(0x55081424); badge(w/2,h/2-10,24f,s.state)
            if(s.state=="Paused") badge(w/2,h/2+6,18f,"RESUME")
            badge(w/2,h/2+22,18f,"RESTART")
        }
        postInvalidateOnAnimation()
    }
    fun release(){ fingers.clear(); dx=0f; dy=0f; lift=0; send() }
    private fun send(){
        val r=dx.toDouble(); val p=if(lift==0) -dy.toDouble() else lift.toDouble()
        host.surface.queueEvent { host.scene.flight.apply { roll=r; pitch=p } }
    }
    override fun onTouchEvent(e:MotionEvent):Boolean {
        val a=e.actionMasked; val k=e.actionIndex; val w=width/u; val h=height/u
        if(a==3){release();return true}
        if(a==0 || a==5){
            val x=e.getX(k)/u; val y=e.getY(k)/u; val state=host.scene.info.state
            if(state.isNotEmpty()){
                if(abs(x-w/2)<19 && a==0){
                    if(abs(y-h/2-22)<8){release();host.surface.queueEvent { host.scene.restart() }}
                    else if(state=="Paused" && abs(y-h/2-6)<8) host.surface.queueEvent { host.scene.flight.pause() }
                }; return true
            }
            if(x<31 && y<20){release();host.surface.queueEvent { host.scene.flight.pause() };return true}
            val role=when {
                hypot(x-24,y-h+23)<19 -> 1
                abs(x-w+47)<10 && y>h-46 -> 2
                abs(x-w+19)<14 && y>h-44 -> 3
                else -> return true
            }
            if(role !in fingers.values) fingers[e.getPointerId(k)]=role
        }
        for(i in 0 until e.pointerCount){
            val id=e.getPointerId(i); val up=(a==1 || a==6) && i==k
            val x=e.getX(i)/u; val y=e.getY(i)/u
            when(fingers[id]){
                1->{ dx=if(up) 0f else ((x-24)/11).coerceIn(-1f,1f); dy=if(up) 0f else ((y-h+23)/11).coerceIn(-1f,1f) }
                2->{val power=((h-13-y)/26).toDouble().coerceIn(0.0,1.0); host.surface.queueEvent {host.scene.flight.power=power}}
                3->lift=if(up) 0 else if(y<h-25) 1 else -1
            }
            if(up) fingers.remove(id)
        }
        send(); return true
    }
}
