package alpine.flight

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Test

/** Captures real rendered frames from the installed app for visual verification. */
class ScreenshotsTest {
    @Test
    fun captureVisualReference() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val m = inst.startActivitySync(
            Intent(inst.targetContext, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as Main

        fun waitFrames(n: Long, timeoutMs: Long = 180000) {
            val start = m.scene.frameCount
            val end = SystemClock.elapsedRealtime() + timeoutMs
            while (m.scene.frameCount < start + n) {
                check(SystemClock.elapsedRealtime() < end) { "Timed out waiting for frames (${m.scene.frameCount - start}/$n)" }
                Thread.sleep(100)
            }
        }

        fun await(condition: (Scene.Info) -> Boolean) {
            val end = SystemClock.elapsedRealtime() + 120000
            while (!condition(m.scene.info)) {
                check(SystemClock.elapsedRealtime() < end) { m.scene.info.toString() }
                Thread.sleep(50)
            }
        }

        fun gl(block: () -> Unit) {
            inst.runOnMainSync { m.surface.queueEvent(block) }
        }

        fun size(): Pair<Float, Float> {
            var result = 0f to 0f
            inst.runOnMainSync {
                val hud = m.hud
                result = hud.contentWidth() to hud.contentHeight()
            }
            return result
        }

        fun dispatch(action: Int, x: Float, y: Float, downTime: Long) {
            inst.runOnMainSync {
                val hud = m.hud
                val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, hud.screenX(x), hud.screenY(y), 0)
                hud.dispatchTouchEvent(event)
                event.recycle()
            }
        }

        fun touch(x: Float, y: Float) {
            val downTime = SystemClock.uptimeMillis()
            dispatch(MotionEvent.ACTION_DOWN, x, y, downTime)
            dispatch(MotionEvent.ACTION_UP, x, y, downTime)
        }

        fun shot(name: String, checkPixels: Boolean = false) {
            val frame = checkNotNull(inst.uiAutomation.takeScreenshot()) { name }
            val folder = checkNotNull(inst.targetContext.getExternalFilesDir(null))
            File(folder, name).outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (checkPixels) {
                val colors = mutableSetOf<Int>()
                for (i in 0..12) for (j in 0..6) {
                    colors += frame.getPixel(frame.width * (i + 1) / 14, frame.height * (j + 1) / 8)
                }
                frame.recycle()
                check(colors.size >= 6) { "Rendered frame $name has only ${colors.size} sampled colors" }
            } else frame.recycle()
        }

        fun place(px: Double, py: Double, pz: Double, hd: Double, pt: Double, sp: Double, pw: Double) {
            gl {
                m.scene.flight.apply {
                    x = px; y = py; z = pz; heading = hd; path = pt
                    bank = 0.0; roll = 0.0; pitch = 0.0; speed = sp; power = pw; state = ""
                }
            }
        }

        try {
            gl {
                m.scene.qualityOverride = .6f
                m.scene.snapWeather(1)
                m.scene.flight.apply { power = .6; speed = 65.0 }
            }
            waitFrames(10)
            shot("01-cruise-clear-noon.png", true)

            gl { m.scene.snapWeather(2) }
            waitFrames(8)
            shot("02-golden-hour.png", true)

            gl { m.scene.snapWeather(4) }
            place(0.0, 42.0, -600.0, 0.0, -.04, 60.0, .55)
            waitFrames(10)
            shot("03-storm-lake.png", true)

            gl { m.scene.snapWeather(3) }
            place(-120.0, 300.0, -900.0, -.45, .02, 62.0, .6)
            waitFrames(10)
            shot("04-mist-mountains.png", true)

            gl { m.scene.snapWeather(1) }
            place(0.0, 60.0, -400.0, .12, -.02, 60.0, .55)
            waitFrames(10)
            shot("05-lake-shore.png", true)

            val (w, h) = size()
            touch(18f, 11f)
            await { it.state == "Paused" }
            waitFrames(4)
            shot("06-pause-overlay.png")

            touch(w / 2 + 47, h / 2 - 31)
            waitFrames(4)
            shot("07-logbook.png")
            touch(10f, 8f)
            waitFrames(4)

            touch(w / 2, h / 2 + 11)
            await { it.state.isEmpty() }
            gl { m.scene.cockpit = true }
            waitFrames(10)
            shot("08-cockpit.png", true)
            gl { m.scene.cockpit = false }
            waitFrames(5)
        } finally {
            inst.runOnMainSync { m.finish() }
        }
    }
}
