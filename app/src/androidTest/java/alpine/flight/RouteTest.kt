package alpine.flight

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.PI
import org.junit.Test

class RouteTest {
    @Test
    fun route() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val m = inst.startActivitySync(
            Intent(inst.targetContext, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as Main

        fun await(condition: (Scene.Info) -> Boolean) {
            val end = SystemClock.elapsedRealtime() + 240000
            while (!condition(m.scene.info)) {
                check(SystemClock.elapsedRealtime() < end) { m.scene.info.toString() }
                Thread.sleep(50)
            }
        }

        fun size(): Pair<Float, Float> {
            var result = 0f to 0f
            inst.runOnMainSync {
                val hud = m.hud
                val unit = minOf(hud.height / 100f, hud.width / 150f)
                result = hud.width / unit to hud.height / unit
            }
            return result
        }

        fun dispatch(action: Int, x: Float, y: Float, downTime: Long) {
            inst.runOnMainSync {
                val hud = m.hud
                val unit = minOf(hud.height / 100f, hud.width / 150f)
                val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x * unit, y * unit, 0)
                hud.dispatchTouchEvent(event)
                event.recycle()
            }
        }

        fun touch(x: Float, y: Float, until: () -> Unit = {}) {
            val downTime = SystemClock.uptimeMillis()
            dispatch(MotionEvent.ACTION_DOWN, x, y, downTime)
            try {
                until()
            } finally {
                dispatch(MotionEvent.ACTION_UP, x, y, downTime)
            }
        }

        fun place(px: Double, py: Double, pz: Double, ph: Double) {
            inst.runOnMainSync {
                m.surface.queueEvent {
                    m.scene.flight.apply {
                        x = px
                        y = py
                        z = pz
                        heading = ph
                        speed = 65.0
                        path = 0.0
                        bank = 0.0
                        roll = 0.0
                        pitch = 0.0
                        power = .6
                        state = ""
                    }
                }
            }
        }

        fun shot(name: String, checkPixels: Boolean = false) {
            val frame = checkNotNull(inst.uiAutomation.takeScreenshot()) { name }
            if (checkPixels) {
                val colors = mutableSetOf<Int>()
                for (i in 0..8) for (j in 0..4) {
                    colors += frame.getPixel(frame.width * (i + 1) / 10, frame.height * (j + 1) / 6)
                }
                check(colors.size >= 5) { "Rendered frame has only ${colors.size} sampled colors" }
            }
            val folder = checkNotNull(inst.targetContext.getExternalFilesDir(null))
            File(folder, name).outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
            frame.recycle()
        }

        try {
            await { it.z < -25 }
            val (w, h) = size()
            shot("01-cruise.png", true)

            touch(w - 47, h - 35) { await { it.power > .8f } }
            check(m.scene.info.power > .8f)

            touch(18f, 11f)
            await { it.state == "Paused" }
            val paused = m.scene.info
            Thread.sleep(500)
            check(m.scene.info == paused)
            shot("02-paused.png")

            touch(w / 2, h / 2 + 6) { await { it.z < paused.z } }

            val cruiseAltitude = m.scene.info.alt
            touch(w - 19, h - 35) { await { it.alt > cruiseAltitude + 5 } }

            touch(w - 19, h - 16) { await { it.state == "Water impact" } }
            shot("03-water-impact.png")
            touch(w / 2, h / 2 + 22) { await { it.state.isEmpty() && it.alt == 180 } }

            var slopeX = 0.0
            var slopeZ = 0.0
            loop@ for (j in 0 until Valley.size step 4) {
                for (i in 0 until Valley.size step 4) {
                    val x = (i - 128) * Valley.cell.toDouble()
                    val z = (j - 128) * Valley.cell.toDouble()
                    val ground = Valley.ground(x, z)
                    if (ground > 100.0 && Valley.ground(x + 120.0, z) > ground + 15.0) {
                        slopeX = x
                        slopeZ = z
                        break@loop
                    }
                }
            }
            val ground = Valley.ground(slopeX, slopeZ)
            check(Valley.ground(slopeX + 120.0, slopeZ) > ground + 15.0)
            place(slopeX, ground + 15, slopeZ, PI / 2)
            touch(35f, h - 23) { await { it.state == "Terrain impact" } }
            shot("04-terrain-impact.png")

            touch(w / 2, h / 2 + 22) { await { it.state.isEmpty() && it.alt == 180 && it.z > -50 } }
            val restartedZ = m.scene.info.z
            await { it.z < restartedZ - 5 && it.state.isEmpty() }
        } finally {
            inst.runOnMainSync { m.finish() }
        }
    }
}
