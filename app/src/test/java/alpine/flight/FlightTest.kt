package alpine.flight

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightTest {
    private fun fly(flight: Flight, seconds: Double) {
        repeat((seconds * 120).roundToInt()) { flight.advance(1.0 / 120) }
    }

    @Test
    fun neutralFlightIsStableForSixtySeconds() {
        fun run(frames: Int, frame: Double): Flight {
            val f = Flight()
            repeat(frames) { f.advance(frame) }
            return f
        }
        val a = run(1800, 1.0 / 30)
        val b = run(8640, 1.0 / 144)
        assertEquals(a.z, b.z, 1e-6)
        assertEquals(a.speed, b.speed, 1e-8)
        assertEquals(65.0, a.speed, .01)
        assertEquals(180, a.y.roundToInt())
        assertEquals("", a.state)
    }

    @Test
    fun controlsChangeSpeedHeightAndHeading() {
        val faster = Flight().apply { power = 1.0 }
        fly(faster, 5.0)
        assertTrue(faster.speed > 65.5)

        val climb = Flight().apply { pitch = 1.0 }
        fly(climb, 2.0)
        assertTrue(climb.y > 182 && climb.path > 0)

        val descend = Flight().apply { pitch = -1.0 }
        fly(descend, 2.0)
        assertTrue(descend.y < 179 && descend.path < 0)

        val turn = Flight().apply { roll = 1.0 }
        fly(turn, 2.0)
        assertTrue(turn.bank > .5 && turn.heading > 0 && turn.x > 0)
    }

    @Test
    fun valleyKeepsWaterRouteAndRaisesIslands() {
        assertTrue(Valley.ground(0.0, 0.0) < 0.0)
        val z = -1550.0
        val phase = z * 2 * PI / (Valley.cell * Valley.size.toDouble()) + PI
        val centerX = (.075 * sin(5 * phase) + .035 * sin(11 * phase)) * (Valley.size * Valley.cell / (2 * PI))
        assertTrue(Valley.ground(centerX + 160.0, z) > 20.0)
    }

    @Test
    fun glideAndStallRecoverWithNoseDownAndPower() {
        val glide = Flight().apply {
            power = 0.0
            pitch = -.2
        }
        fly(glide, 10.0)
        assertTrue(glide.y < 179.0 && glide.speed < 65.0 && glide.state.isEmpty())

        val stall = Flight().apply {
            speed = 20.0
            y = 600.0
            path = .2
            pitch = 1.0
            power = .2
        }
        fly(stall, 1.0)
        assertTrue(stall.stalled)
        stall.pitch = -1.0
        stall.power = 1.0
        fly(stall, 8.0)
        assertTrue(stall.speed > 34.0)
        assertFalse(stall.stalled)
        assertTrue(stall.state.isEmpty())
    }

    @Test
    fun pauseStopsTimeAndImpactsStopFlight() {
        val f = Flight()
        f.pause()
        val startZ = f.z
        fly(f, 1.0)
        assertEquals(startZ, f.z, 0.0)
        f.pause()
        f.advance(1.0 / 120)
        assertTrue(f.z < startZ)

        val water = Flight().apply {
            this.x = 0.0
            this.z = 0.0
            this.y = 0.0
        }
        check(Valley.ground(water.x, water.z) < 0)
        water.advance(1.0 / 120)
        assertEquals("Water impact", water.state)

        var slopeX = 0.0
        var slopeZ = 0.0
        loop@ for (j in 0 until Valley.size step 4) {
            for (i in 0 until Valley.size step 4) {
                val gx = (i - 128) * Valley.cell.toDouble()
                val gz = (j - 128) * Valley.cell.toDouble()
                if (Valley.ground(gx, gz) > 120.0) {
                    slopeX = gx
                    slopeZ = gz
                    break@loop
                }
            }
        }
        val ridge = Valley.ground(slopeX, slopeZ)
        assertTrue(ridge > 120.0)
        val terrain = Flight().apply {
            this.x = slopeX
            this.z = slopeZ
            this.y = ridge * .5
        }
        terrain.advance(1.0 / 120)
        assertEquals("Terrain impact", terrain.state)
    }
}
