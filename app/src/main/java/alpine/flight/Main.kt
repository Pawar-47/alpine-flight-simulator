package alpine.flight

import android.annotation.TargetApi
import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

class Main : Activity() {
    lateinit var surface: GLSurfaceView
    val scene = Scene()
    lateinit var hud: Hud

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        surface = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 24, 0)
            setRenderer(scene)
            keepScreenOn = true
        }
        hud = Hud(this)
        val root = FrameLayout(this)
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))
        root.addView(hud, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    override fun onPause() {
        hud.release()
        scene.last = 0L
        surface.queueEvent { scene.pauseIfFlying() }
        surface.onPause()
        super.onPause()
    }

    @TargetApi(Build.VERSION_CODES.Q)
    fun thermalStatus(): Int {
        if (Build.VERSION.SDK_INT < 29) return 0
        return (getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0).coerceIn(0, 6)
    }

    @Suppress("DEPRECATION")
    private fun legacyImmersive() {
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    @TargetApi(Build.VERSION_CODES.R)
    private fun immersiveModern() {
        window.setDecorFitsSystemWindows(false)
        window.insetsController?.apply {
            hide(WindowInsets.Type.systemBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun immersive() {
        if (Build.VERSION.SDK_INT >= 30) immersiveModern() else legacyImmersive()
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    override fun onResume() {
        super.onResume()
        scene.last = 0L
        immersive()
        surface.onResume()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }
}

class Hud(val host: Main) : View(host) {
    private val ink = Paint(3).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val stroke = Paint(3).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(3).apply { style = Paint.Style.FILL }
    private val shape = Path()
    private val box = RectF()
    private val fingers = mutableMapOf<Int, Int>()
    private var dx = 0f
    private var dy = 0f
    private var lift = 0
    private var frames = 0

    private var safeL = 0f
    private var safeR = 0f
    private var safeT = 0f
    private var safeB = 0f
    private val u get() = min((height - safeT - safeB) / 100f, (width - safeL - safeR) / 150f)

    @TargetApi(Build.VERSION_CODES.P)
    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (Build.VERSION.SDK_INT >= 28) {
            insets.displayCutout?.let {
                safeL = it.safeInsetLeft.toFloat()
                safeR = it.safeInsetRight.toFloat()
                safeT = it.safeInsetTop.toFloat()
                safeB = it.safeInsetBottom.toFloat()
            }
        }
        return super.onApplyWindowInsets(insets)
    }

    fun contentWidth(): Float = (width - safeL - safeR) / u
    fun contentHeight(): Float = (height - safeT - safeB) / u
    fun screenX(x: Float): Float = safeL + x * u
    fun screenY(y: Float): Float = safeT + y * u

    override fun onDraw(c: Canvas) {
        if (++frames % 120 == 0) host.scene.thermal = host.thermalStatus()
        val w = contentWidth()
        val h = contentHeight()
        val s = host.scene.info
        c.save()
        c.translate(safeL, safeT)
        c.scale(u, u)

        fun glass(x1: Float, y1: Float, x2: Float, y2: Float, radius: Float) {
            box.set(x1, y1, x2, y2)
            ink.color = 0x7C0E1B2A
            c.drawRoundRect(box, radius, radius, ink)
            stroke.color = 0x45E4F2FF
            stroke.strokeWidth = .55f
            c.drawRoundRect(box, radius, radius, stroke)
        }
        fun text(value: String, x: Float, y: Float, size: Float, alpha: Float = 1f) {
            ink.color = ((alpha * 255).toInt().coerceIn(0, 255) shl 24) or 0xF4FAFF
            ink.textSize = size
            c.drawText(value, x, y, ink)
        }
        fun pill(cx: Float, cy: Float, halfW: Float, halfH: Float, value: String, size: Float) {
            glass(cx - halfW, cy - halfH, cx + halfW, cy + halfH, halfH)
            text(value, cx, cy + size * .34f, size)
        }

        // Pause card.
        glass(3f, 5.5f, 16f, 18.5f, 4.2f)
        fill.color = 0xF4FAFF
        box.set(7f, 9f, 8.7f, 15f); c.drawRoundRect(box, .6f, .6f, fill)
        box.set(10.5f, 9f, 12.2f, 15f); c.drawRoundRect(box, .6f, .6f, fill)

        // Speed card with a small gauge.
        glass(22f, 4f, 68f, 19.5f, 5.4f)
        stroke.color = 0xE8F4FAFF.toInt()
        stroke.strokeWidth = .9f
        c.drawCircle(30.5f, 12.2f, 4.2f, stroke)
        c.drawLine(30.5f, 12.2f, 33.2f, 9.4f, stroke)
        text("SPEED", 50.5f, 9.1f, 2.35f, .64f)
        text("${s.speed}", 48f, 16.1f, 5.35f)
        text("KM/H", 61.1f, 15.8f, 2.55f, .78f)

        // Altitude card with peak glyph.
        val al = w - 68f
        glass(al, 4f, w - 3f, 19.5f, 5.4f)
        shape.reset()
        shape.moveTo(al + 8.2f, 15.2f); shape.lineTo(al + 12.1f, 8.5f); shape.lineTo(al + 16f, 15.2f); shape.close()
        c.drawPath(shape, fill)
        text("ALTITUDE", w - 34f, 9.1f, 2.35f, .64f)
        text("${s.alt}", w - 41f, 16.1f, 5.35f)
        text("M", w - 25.5f, 15.8f, 2.9f, .78f)

        // Aiming reticle.
        stroke.color = 0xD9FFFFFF.toInt()
        stroke.strokeWidth = .6f
        c.drawCircle(w / 2, h / 2, 2.35f, stroke)
        val gap = 3.5f
        val end = 5.8f
        c.drawLine(w / 2 - end, h / 2, w / 2 - gap, h / 2, stroke)
        c.drawLine(w / 2 + gap, h / 2, w / 2 + end, h / 2, stroke)
        c.drawLine(w / 2, h / 2 - end, w / 2, h / 2 - gap, stroke)
        c.drawLine(w / 2, h / 2 + gap, w / 2, h / 2 + end, stroke)
        fill.color = 0xE8FFFFFF.toInt()
        c.drawCircle(w / 2, h / 2, .45f, fill)

        if (s.state.isEmpty()) {
            // Glass joystick with four direction arrows and a soft thumb.
            val cx = 24f
            val cy = h - 23f
            fill.color = 0x6E0D1B2A
            c.drawCircle(cx, cy, 16f, fill)
            stroke.color = 0x9EE4F2FF.toInt()
            stroke.strokeWidth = 1.05f
            c.drawCircle(cx, cy, 16f, stroke)
            fill.color = 0x24FFFFFF
            c.drawCircle(cx, cy, 12.7f, fill)
            fill.color = 0xD9F4FAFF.toInt()
            fun arrow(ax: Float, ay: Float) {
                val px = -ay
                val py = ax
                shape.reset()
                shape.moveTo(cx + ax * 15f, cy + ay * 15f)
                shape.lineTo(cx + ax * 11.2f + px * 2.35f, cy + ay * 11.2f + py * 2.35f)
                shape.lineTo(cx + ax * 11.2f - px * 2.35f, cy + ay * 11.2f - py * 2.35f)
                shape.close()
                c.drawPath(shape, fill)
            }
            arrow(0f, -1f); arrow(0f, 1f); arrow(-1f, 0f); arrow(1f, 0f)
            fill.color = 0xC7D5DCE2.toInt()
            c.drawCircle(cx + dx * 9.3f, cy + dy * 9.3f, 5.2f, fill)
            stroke.color = 0x66FFFFFF
            stroke.strokeWidth = .55f
            c.drawCircle(cx + dx * 9.3f, cy + dy * 9.3f, 5.2f, stroke)

            // Round fly-up and fly-down buttons with top-view aircraft silhouettes.
            fun aircraftButton(bx: Float, by: Float, up: Boolean, label: String) {
                fill.color = 0x730D1B2A
                c.drawCircle(bx, by, 9.3f, fill)
                stroke.color = 0x9EE4F2FF.toInt()
                stroke.strokeWidth = .85f
                c.drawCircle(bx, by, 9.3f, stroke)
                c.save()
                c.translate(bx, by - 1.3f)
                if (!up) c.rotate(180f)
                shape.reset()
                shape.moveTo(0f, -4.7f)
                shape.lineTo(1.15f, -1.7f)
                shape.lineTo(4.3f, .1f)
                shape.lineTo(4.3f, 1.1f)
                shape.lineTo(1.15f, .45f)
                shape.lineTo(1.15f, 2.9f)
                shape.lineTo(2.3f, 3.8f)
                shape.lineTo(2.3f, 4.5f)
                shape.lineTo(0f, 3.7f)
                shape.lineTo(-2.3f, 4.5f)
                shape.lineTo(-2.3f, 3.8f)
                shape.lineTo(-1.15f, 2.9f)
                shape.lineTo(-1.15f, .45f)
                shape.lineTo(-4.3f, 1.1f)
                shape.lineTo(-4.3f, .1f)
                shape.lineTo(-1.15f, -1.7f)
                shape.close()
                fill.color = 0xF4FAFF
                c.drawPath(shape, fill)
                c.restore()
                text(label, bx, by + 6.7f, 2.25f, .92f)
            }
            aircraftButton(w - 19f, h - 36f, true, "UP")
            aircraftButton(w - 19f, h - 16.5f, false, "DOWN")

            // Throttle rail and knob.
            val tx = w - 47f
            val knob = h - 13f - 26f * s.power
            glass(tx - 5.3f, h - 43.5f, tx + 5.3f, h - 8.5f, 5.3f)
            fill.color = 0x33FFFFFF
            box.set(tx - 2.3f, knob, tx + 2.3f, h - 10.5f)
            c.drawRoundRect(box, 2.3f, 2.3f, fill)
            fill.color = 0xF4FAFF
            c.drawCircle(tx, knob, 4.1f, fill)
            stroke.color = 0x66FFFFFF
            stroke.strokeWidth = .5f
            c.drawCircle(tx, knob, 4.1f, stroke)
            pill(tx, h - 51f, 11.5f, 4.6f, "THR ${(100 * s.power).roundToInt()}%", 2.65f)
        } else {
            c.drawColor(0x76101C2B)
            glass(w / 2 - 64f, h / 2 - 33f, w / 2 + 64f, h / 2 + 34f, 9f)
            text(s.state, w / 2, h / 2 - 15f, 6.6f)
            if (s.state == "Paused") pill(w / 2, h / 2 + 6f, 27f, 6.1f, "RESUME", 3.6f)
            pill(w / 2, h / 2 + 22f, 27f, 6.1f, "RESTART", 3.6f)
        }
        c.restore()
        postInvalidateOnAnimation()
    }

    fun release() {
        fingers.clear()
        dx = 0f
        dy = 0f
        lift = 0
        send()
    }

    private fun send() {
        val r = dx.toDouble()
        val p = if (lift == 0) -dy.toDouble() else lift.toDouble()
        host.surface.queueEvent {
            host.scene.flight.apply {
                roll = r
                pitch = p
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val action = e.actionMasked
        val index = e.actionIndex
        val w = contentWidth()
        val h = contentHeight()
        if (action == MotionEvent.ACTION_CANCEL) {
            release()
            return true
        }
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val x = (e.getX(index) - safeL) / u
            val y = (e.getY(index) - safeT) / u
            val state = host.scene.info.state
            if (state.isNotEmpty()) {
                if (action == MotionEvent.ACTION_DOWN && abs(x - w / 2) < 29) {
                    if (abs(y - h / 2 - 22) < 8) {
                        release()
                        host.surface.queueEvent { host.scene.restart() }
                    } else if (state == "Paused" && abs(y - h / 2 - 6) < 8) {
                        release()
                        host.surface.queueEvent { host.scene.togglePause() }
                    }
                }
                return true
            }
            if (action == MotionEvent.ACTION_DOWN && x < 21 && y < 22) {
                release()
                host.surface.queueEvent { host.scene.togglePause() }
                return true
            }
            val role = when {
                hypot(x - 24, y - h + 23) < 19 -> 1
                abs(x - w + 47) < 10 && y > h - 46 -> 2
                abs(x - w + 19) < 14 &&
                    (abs(y - (h - 36)) < 12 || abs(y - (h - 16.5f)) < 12) -> 3
                else -> null
            }
            if (role != null && role !in fingers.values) fingers[e.getPointerId(index)] = role
        }
        for (i in 0 until e.pointerCount) {
            val id = e.getPointerId(i)
            val up = (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) && i == index
            val x = (e.getX(i) - safeL) / u
            val y = (e.getY(i) - safeT) / u
            when (fingers[id]) {
                1 -> {
                    dx = if (up) 0f else ((x - 24) / 11).coerceIn(-1f, 1f)
                    dy = if (up) 0f else ((y - h + 23) / 11).coerceIn(-1f, 1f)
                }
                2 -> {
                    val power = ((h - 13 - y) / 26).toDouble().coerceIn(0.0, 1.0)
                    host.surface.queueEvent { host.scene.flight.power = power }
                }
                3 -> lift = if (up) 0 else if (y < h - 26.25f) 1 else -1
                else -> Unit
            }
            if (up) fingers.remove(id)
        }
        send()
        return true
    }
}
