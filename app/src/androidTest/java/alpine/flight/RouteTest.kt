package alpine.flight
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import java.io.File
import kotlin.math.PI

class RouteTest {
 @Test fun route(){
    val inst=InstrumentationRegistry.getInstrumentation()
    val m=inst.startActivitySync(Intent(inst.targetContext,Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as Main
    fun await(condition:(Scene.Info)->Boolean){
        val end=SystemClock.elapsedRealtime()+240000
        while(!condition(m.scene.info)) { check(SystemClock.elapsedRealtime()<end){m.scene.info.toString()}; Thread.sleep(50) }
    }
    fun touch(x:Float,y:Float,until:()->Unit={}){
        val t=SystemClock.uptimeMillis()
        fun dispatch(action:Int)=inst.runOnMainSync {
            val h=m.hud;val u=minOf(h.height/100f,h.width/150f)
            val e=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,when { x<0 -> h.width+x*u; x==0f -> h.width/2f; else -> x*u },if(y<0) h.height+y*u else y*u,0)
            h.dispatchTouchEvent(e);e.recycle()
        }
        dispatch(0);try{until()}finally{dispatch(1)}
    }
    fun place(x:Double,y:Double,z:Double,heading:Double){
        inst.runOnMainSync { m.surface.queueEvent { m.scene.flight.apply {
            this.x=x;this.y=y;this.z=z;this.heading=heading;speed=65.0;path=0.0;bank=0.0;roll=0.0;pitch=0.0;power=.6;state=""
        } } }
    }
    fun shot(name:String,checkPixels:Boolean=false){
        val frame=checkNotNull(inst.uiAutomation.takeScreenshot()){name}
        if(checkPixels){
            val colors=mutableSetOf<Int>()
            for(i in 0..8) for(j in 0..4) colors+=frame.getPixel(frame.width*(i+1)/10,frame.height*(j+1)/6)
            check(colors.size>=5){"Rendered frame has only ${colors.size} sampled colors"}
        }
        val folder=checkNotNull(inst.targetContext.getExternalFilesDir(null))
        File(folder,name).outputStream().use { frame.compress(Bitmap.CompressFormat.PNG,100,it) }
        frame.recycle()
    }
    try {
        await{it.z < -25}
        shot("01-cruise.png",true)
        touch(-47f,-35f){await{it.power>.8f}}
        check(m.scene.info.power>.8f)
        touch(18f,11f);await{it.state=="Paused"}
        val paused=m.scene.info;Thread.sleep(500);check(m.scene.info==paused)
        shot("02-paused.png")
        touch(0f,56f);await{it.z<paused.z}
        touch(-19f,-16f){await{it.state=="Water impact"}}
        shot("03-water-impact.png")
        touch(0f,72f);await{it.state=="" && it.alt==180}
        val slopeX=720.0;val slopeZ=0.0;val ground=Valley.ground(slopeX,slopeZ)
        check(ground>100.0)
        place(slopeX,ground+30,slopeZ,PI/2)
        touch(35f,-23f){await{it.state=="Terrain impact"}}
        shot("04-terrain-impact.png")
        touch(0f,72f);await{it.state=="" && it.alt==180 && it.z>-50}
        val restartedZ=m.scene.info.z
        await{it.z<restartedZ-5 && it.state==""}
    } finally {inst.runOnMainSync{m.finish()}}
 }
}
