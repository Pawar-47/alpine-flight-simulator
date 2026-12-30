package alpine.flight

import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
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
