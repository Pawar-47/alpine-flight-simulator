package alpine.flight

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/** Height field sampled identically by the renderer and the flight collision test. */
object Valley {
    const val size = 256
    const val cell = 48
    private val grid = FloatArray(size * size) { index ->
        val i = index % size
        val j = index / size
        val x = (i - 128) * 2.0 * Math.PI / size
        val z = j * 2.0 * Math.PI / size
        val d = abs(sin((x - .075 * sin(5 * z) - .035 * sin(11 * z)) / 2)) * 3900
        val ridge = 1 + .25 * sin(8 * x + 5 * z) + .17 * cos(13 * z - 4 * x) +
            .09 * sin(29 * x + 21 * z) + .05 * cos(59 * z + 47 * x)
        val wx = (i - 128) * cell.toDouble()
        val wz = (j - 128) * cell.toDouble()
        val centerWx = (.075 * sin(5 * z) + .035 * sin(11 * z)) * (size * cell / (2.0 * Math.PI))
        fun island(cx: Double, cz: Double, height: Double, radius: Double): Double {
            val dx = wx - cx
            val dz = wz - cz
            return height * exp(-(dx * dx + dz * dz) / (2 * radius * radius))
        }
        val islands = island(centerWx + 160.0, -1550.0, 300.0, 72.0) +
            island(centerWx - 150.0, -3300.0, 260.0, 66.0)
        ((d - 380) * .55 * ridge + islands).toFloat()
    }

    fun node(i: Int, j: Int) = grid[(j and 255) * size + (i and 255)]

    fun ground(x: Double, z: Double): Double {
        val u = x / cell + 128
        val v = z / cell + 128
        val i = floor(u).toInt()
        val j = floor(v).toInt()
        val a = u - i
        val b = v - j
        val p = node(i, j)
        val q = node(i + 1, j)
        val r = node(i, j + 1)
        val s = node(i + 1, j + 1)
        return if (a + b <= 1) p + a * (q - p) + b * (r - p) else s + (1 - a) * (r - s) + (1 - b) * (q - s)
    }
}

/** Assisted point-mass flight using lift, thrust, gravity and quadratic drag at a fixed 120 Hz. */
class Flight {
    var x = 0.0
    var y = 180.0
    var z = 0.0
    var speed = 65.0
    var bank = 0.0
    var heading = 0.0
    var path = 0.0
    var roll = 0.0
    var pitch = 0.0
    var power = .6
    var state = ""
    var stalled = false
    private var remaining = 0.0

    fun pause() {
        if (state.isEmpty()) state = "Paused" else if (state == "Paused") state = ""
        roll = 0.0
        pitch = 0.0
        remaining = 0.0
    }

    fun advance(seconds: Double) {
        if (state.isNotEmpty()) return
        remaining += seconds.coerceIn(0.0, .1) * TICK_RATE
        while (remaining >= 1.0 - 1e-10 && state.isEmpty()) {
            tick()
            remaining -= 1.0
        }
    }

    private fun tick() {
        val dt = 1.0 / TICK_RATE
        bank += (roll * .95 - bank) * (1 - exp(-3 * dt))
        // 1000 kg, 16 m² wing, rho 1.1: qs = 0.5 * rho * wing * speed².
        val qs = 8.8 * speed * speed
        val cl = ((9.81 * cos(path) + (.22 * pitch - path) * speed * .85) * 1000 / (qs * cos(bank)))
            .coerceIn(-.6, 1.45)
        val lift = qs * cl
        val stall = ((36.0 - speed) / 10.0).coerceIn(0.0, 1.0)
        stalled = stall > .25
        val effectiveLift = lift * (1 - .4 * stall)
        val drag = qs * (.032 + .055 * cl * cl + .03 * stall)
        val trimQ = 8.8 * 65 * 65
        val thrust = power / .6 * (trimQ * .032 + .055 * 9810 * 9810 / trimQ) * (1 - .25 * stall)
        speed = max(10.0, speed + dt * ((thrust - drag) / 1000 - 9.81 * sin(path)))
        path = (path + dt * (effectiveLift * cos(bank) / 1000 - 9.81 * cos(path)) / speed).coerceIn(-1.2, .6)
        heading += dt * effectiveLift * sin(bank) / (1000 * speed * cos(path))
        x += dt * speed * cos(path) * sin(heading)
        z -= dt * speed * cos(path) * cos(heading)
        y += dt * speed * sin(path)
        val ground = Valley.ground(x, z)
        if (y <= max(0.0, ground) + 1) state = if (ground > 0) "Terrain impact" else "Water impact"
    }

    private companion object {
        const val TICK_RATE = 120.0
    }
}
