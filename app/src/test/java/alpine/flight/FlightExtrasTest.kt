package alpine.flight

import kotlin.math.max
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightExtrasTest {
    @Test
    fun weatherPresetsAreValidAndBlendTowardTarget() {
        assertEquals(5, Weather.names.size)
        for (i in Weather.names.indices) {
            val p = Weather.preset(i)
            assertEquals("preset $i", Weather.COUNT, p.size)
            val len = sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2])
            assertEquals("sun length $i", 1f, len, .01f)
            assertTrue(p.all { it.isFinite() })
        }
        val current = Weather.preset(0)
        val storm = Weather.preset(4)
        Weather.blend(current, storm, 1f)
        assertEquals(storm[Weather.FOG], current[Weather.FOG], .001f)
        assertEquals(storm[Weather.WAVES], current[Weather.WAVES], .001f)
        assertEquals(1f, sqrt(current[0] * current[0] + current[1] * current[1] + current[2] * current[2]), .001f)
    }

    @Test
    fun tourHasSafeCheckpointsAndCanRestartAfterReset() {
        val tour = Tour()
        assertEquals(Tour.COUNT, tour.points.size)
        val f = Flight()
        for (cp in tour.points) {
            assertTrue(cp.y - max(0.0, Valley.ground(cp.x, cp.z)) > 20.0)
            f.x = cp.x; f.y = cp.y; f.z = cp.z
            assertTrue(tour.update(f, .016f))
        }
        assertTrue(tour.complete)
        assertEquals(Tour.COUNT, tour.current)
        assertEquals(Tour.COUNT, tour.pulseCount)

        tour.reset()
        assertFalse(tour.complete)
        assertEquals(0, tour.current)
        val first = tour.points[0]
        f.x = first.x; f.y = first.y; f.z = first.z
        assertTrue(tour.update(f, .016f))
        assertEquals(1, tour.current)
        assertFalse(tour.complete)
    }

    @Test
    fun logbookRoundTripsAndKeepsNewestFlights() {
        val records = listOf(
            FlightRecord(1_700_000_000_000L, 95, 8200, 940, 310, 8, "Paused"),
            FlightRecord(1_700_000_100_000L, 14, 780, 175, 270, 2, "Water impact")
        )
        assertEquals(records, LogbookFormat.decode(LogbookFormat.encode(records)))
        val parsed = LogbookFormat.decode("bad line\n1700|1|2|3|4|5|Terrain impact\n1700|x|2|3|4|5|Paused")
        assertEquals(1, parsed.size)
        assertEquals("Terrain impact", parsed[0].outcome)

        val log = FlightLog(limit = 20)
        repeat(25) { i ->
            log.add(FlightRecord(1000L + i, 10, 100, 200, 220, 1, "Paused"))
        }
        assertEquals(20, log.size)
        assertEquals(1024L, log.all().first().time)
        assertEquals(1005L, log.all().last().time)
        log.clear()
        assertTrue(log.all().isEmpty())
    }

    @Test
    fun audioSynthProducesSignalAndHonorsMute() {
        val synth = AudioSynth(44100)
        synth.targetActive = true
        synth.targetPower = 1f
        synth.targetSpeed = 100f
        val buffer = ShortArray(2048)
        synth.fill(buffer)
        assertTrue(buffer.any { it.toInt() != 0 })
        synth.muted = true
        synth.fill(buffer)
        assertTrue(buffer.all { it.toInt() == 0 })
        synth.muted = false
        synth.impact(true)
        synth.checkpoint(true)
        synth.fill(buffer)
        assertTrue(buffer.any { it.toInt() != 0 })
        assertTrue(buffer.all { it.toInt() in -32768..32767 })
    }
}
