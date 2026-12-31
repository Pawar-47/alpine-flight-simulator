package alpine.flight

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Height field sampled identically by the renderer and the flight collision test. */
object Valley {
    const val size = 256
    const val cell = 48

    private fun hash(x: Int, y: Int, seed: Int): Double {
        var h = x * 374761393 + y * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0x7fffffff).toDouble() / 2147483647.0
    }

    private fun periodicNoise(u: Double, v: Double, cells: Int, seed: Int): Double {
        val gx = u * cells
        val gy = v * cells
        val x0 = floor(gx).toInt()
        val y0 = floor(gy).toInt()
        val fx = gx - x0
        val fy = gy - y0
        fun corner(ix: Int, iy: Int): Double {
            val wx = ((ix % cells) + cells) % cells
            val wy = ((iy % cells) + cells) % cells
            return hash(wx, wy, seed)
        }
        val sx = fx * fx * (3.0 - 2.0 * fx)
        val sy = fy * fy * (3.0 - 2.0 * fy)
        val a = corner(x0, y0)
        val b = corner(x0 + 1, y0)
        val c = corner(x0, y0 + 1)
        val d = corner(x0 + 1, y0 + 1)
        val top = a + (b - a) * sx
        val bottom = c + (d - c) * sx
        return top + (bottom - top) * sy
    }

    /** Periodic domain-warped ridged multifractal with weight feedback, giving sharp crests and eroded basins. */
    private fun erosion(u: Double, v: Double, octaves: Int = 6): Double {
        val t = 2.0 * Math.PI
        val warpU = periodicNoise(u, v, 3, 101) - .5
        val warpV = periodicNoise(u + .31, v + .57, 3, 137) - .5
        var total = 0.0
        var normal = 0.0
        var amplitude = 1.0
        var cells = 3
        var weight = 1.0
        for (octave in 0 until octaves) {
            val fold = .11 / (1.0 + octave * .7)
            val wu = u + warpU * fold * (1.0 + .25 * octave) + .016 * sin(t * (v * 2.0 + octave * .23))
            val wv = v + warpV * fold * (1.0 + .25 * octave) + .014 * sin(t * (u * 2.0 + octave * .29))
            val n = periodicNoise(wu, wv, cells, 47 + octave * 31)
            val ridge = 1.0 - abs(n * 2.0 - 1.0)
            val sharp = Math.pow(ridge, 1.25 + octave * .10)
            val eroded = sharp * weight
            weight = (.26 + .74 * eroded).coerceIn(.12, 1.0)
            total += eroded * amplitude
            normal += amplitude
            amplitude *= .50
            cells *= 2
        }
        return Math.pow((total / normal).coerceIn(0.0, 1.0), 1.12).coerceIn(0.0, 1.0)
    }

    private fun smoothstep(a: Double, b: Double, x: Double): Double {
        val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    }

    private val grid = buildTerrain()

    private fun buildTerrain(): FloatArray {
        val raw = FloatArray(size * size) { index ->
            val i = index % size
            val j = index / size
            val u = i.toDouble() / size
            val v = j.toDouble() / size
            val x = (i - 128) * 2.0 * Math.PI / size
            val z = j * 2.0 * Math.PI / size
            val d = abs(sin((x - .075 * sin(5 * z) - .035 * sin(11 * z)) / 2)) * 3900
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
            val basin = if (d < 380.0) (d - 380.0) * .55 else
                55.0 * smoothstep(380.0, 980.0, d) + 45.0 * smoothstep(520.0, 1300.0, d)
            val wall = smoothstep(760.0, 2050.0, d)
            val mass = smoothstep(720.0, 2700.0, d) * 360.0
            val ridge = erosion(u, v)
            val secondary = erosion(u * 2.0 + .37, v * 2.0 + .61, 4)
            val peaks = ridge * .78 + secondary * .22
            val mountains = 95.0 + Math.pow(peaks, 1.08) * 1520.0
            val ribs = (ridge - .45).coerceAtLeast(0.0) * 26.0 * smoothstep(430.0, 900.0, d)
            val h = basin + wall * mountains + mass + ribs + islands
            h.toFloat()
        }
        return erodeTerrain(raw)
    }

    /** Thermal talus relaxation followed by steepest-descent hydraulic flow carving. */
    private fun erodeTerrain(base: FloatArray): FloatArray {
        val n = size
        val total = n * n
        var h = base.copyOf()
        val dx = intArrayOf(1, 0, -1, 0)
        val dz = intArrayOf(0, 1, 0, -1)

        // Thermal erosion: move material down slopes steeper than the talus threshold.
        repeat(2) {
            val next = h.copyOf()
            for (j in 0 until n) for (i in 0 until n) {
                val idx = j * n + i
                val center = h[idx]
                if (center < 12f) continue
                var best = -1
                var bestDrop = 0f
                for (k in 0 until 4) {
                    val ii = (i + dx[k] + n) % n
                    val jj = (j + dz[k] + n) % n
                    val other = jj * n + ii
                    val drop = center - h[other]
                    if (drop > bestDrop) {
                        bestDrop = drop
                        best = other
                    }
                }
                if (best >= 0 && bestDrop > 2.0f && h[best] > 10f) {
                    val move = (bestDrop - 2.0f) * .085f
                    next[idx] -= move
                    next[best] += move
                }
            }
            h = next
        }

        // Hydraulic erosion: accumulate runoff along steepest descent, then carve by discharge and slope.
        repeat(2) {
            val order = (0 until total).sortedByDescending { h[it] }
            val receiver = IntArray(total) { -1 }
            val flow = FloatArray(total) { 1f }
            for (j in 0 until n) for (i in 0 until n) {
                val idx = j * n + i
                val center = h[idx]
                if (center < 12f) continue
                var best = -1
                var bestDrop = 0f
                for (k in 0 until 4) {
                    val ii = (i + dx[k] + n) % n
                    val jj = (j + dz[k] + n) % n
                    val other = jj * n + ii
                    val drop = center - h[other]
                    if (drop > bestDrop) {
                        bestDrop = drop
                        best = other
                    }
                }
                receiver[idx] = best
            }
            for (idx in order) {
                val r = receiver[idx]
                if (r >= 0) flow[r] += flow[idx]
            }
            for (idx in order) {
                val r = receiver[idx]
                if (r < 0 || h[idx] < 14f) continue
                val drop = max(0f, h[idx] - h[r])
                val carve = min(h[idx] - 12f, .010f * sqrt(flow[idx]) * min(drop, 14f))
                if (carve <= 0f) continue
                h[idx] -= carve
                if (h[r] > 12f) h[r] += carve * .30f
            }
        }
        return h
    }

    /** Non-collision near-field relief for the camera-following visual terrain patch. */
    fun fineRelief(x: Double, z: Double): Float {
        val u = x / (size * cell.toDouble())
        val v = z / (size * cell.toDouble())
        val broad = erosion(u * 2.0, v * 2.0, 4)
        val fine = erosion(u * 4.0 + .137, v * 4.0 + .271, 3)
        return ((broad * .55 + fine * .45 - .45) * 3.6).toFloat()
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
