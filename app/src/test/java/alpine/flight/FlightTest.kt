package alpine.flight
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class FlightTest {
 @Test fun neutralFlightIsStableForSixtySeconds(){
    fun run(frames:Int,frame:Double):Flight { val f=Flight(); repeat(frames){f.advance(frame)};return f }
    val a=run(1800,1.0/30);val b=run(8640,1.0/144)
    assertEquals(a.z,b.z,1e-6);assertEquals(a.speed,b.speed,1e-8)
    assertEquals(65.0,a.speed,.01);assertEquals(180,a.y.roundToInt());assertEquals("",a.state)
 }
 @Test fun controlsChangeSpeedHeightAndHeading(){
    val faster=Flight().apply { power=1.0 };faster.advance(5.0);assertTrue(faster.speed>65.5)
    val climb=Flight().apply { pitch=1.0 };climb.advance(2.0);assertTrue(climb.y>182 && climb.path>0)
    val descend=Flight().apply { pitch=-1.0 };descend.advance(2.0);assertTrue(descend.y<179 && descend.path<0)
    val turn=Flight().apply { roll=1.0 };turn.advance(2.0);assertTrue(turn.bank>.5 && turn.heading>0 && turn.x>0)
 }
 @Test fun pauseStopsTimeAndImpactsRestart() {
    val f=Flight();f.pause();val z=f.z
    repeat(120){f.advance(1.0/60)};assertEquals(z,f.z,0.0)
    f.pause();f.advance(1.0/120);assertTrue(f.z<z)
    f.y=0.0;f.advance(1.0/120);assertEquals("Water impact",f.state)
    val slope=Flight().apply { x=1400.0; z=3200.0; y=Valley.ground(x,z) }
    slope.advance(1.0/120);assertEquals("Terrain impact",slope.state)
 }
}
