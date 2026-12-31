package alpine.flight

import android.annotation.SuppressLint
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
import android.window.OnBackInvokedDispatcher
import android.widget.FrameLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class Main : Activity() {
    lateinit var surface: GLSurfaceView
    lateinit var scene: Scene
    lateinit var logbook: LogbookStore
    lateinit var sound: Sound
    lateinit var hud: Hud

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        logbook = LogbookStore(applicationContext)
        sound = Sound(this)
        scene = Scene { record -> runOnUiThread { logbook.add(record) } }
        surface = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 24, 0)
            setRenderer(scene)
            setPreserveEGLContextOnPause(true)
            keepScreenOn = true
        }
        hud = Hud(this)
        val root = FrameLayout(this)
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))
        root.addView(hud, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 33) registerPredictiveBack()
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private fun registerPredictiveBack() {
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
            if (!hud.closeLogbook()) finish()
        }
    }

    override fun onPause() {
        hud.release()
        sound.pause()
        scene.last = 0L
        surface.queueEvent { scene.pauseIfFlying() }
        surface.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        scene.last = 0L
        sound.resume()
        immersive()
        surface.onResume()
    }

    override fun onDestroy() {
        sound.release()
        super.onDestroy()
    }

    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (hud.closeLogbook()) return
        super.onBackPressed()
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
    private val dateFormat = SimpleDateFormat("MMM d  HH:mm", Locale.US)
    private var dx = 0f
    private var dy = 0f
    private var lift = 0
    private var frames = 0
    private var safeL = 0f
    private var safeR = 0f
    private var safeT = 0f
    private var safeB = 0f
    private var inLogbook = false
    private var logScroll = 0f
    private var logStartY = 0f
    private var logStartScroll = 0f
    private var logDragging = false
    private var logMoved = false
    private var confirmClear = false
    private var lastState = ""
    private var lastRingPulse = 0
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

    private fun timeText(total: Int): String {
        val t = total.coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", t / 60, t % 60)
    }

    private fun distanceText(m: Int): String =
        if (m >= 1000) String.format(Locale.US, "%.1f km", m / 1000.0) else "$m m"

    override fun onDraw(c: Canvas) {
        if (++frames % 120 == 0) host.scene.thermal = host.thermalStatus()
        val w = contentWidth()
        val h = contentHeight()
        val s = host.scene.info
        host.sound.update(s.speed / 3.6f, s.power, s.stalled && s.state.isEmpty(), s.state.isEmpty())
        if (s.state != lastState) {
            if (s.state == "Water impact" || s.state == "Terrain impact") host.sound.impact(s.state == "Water impact")
            lastState = s.state
        }
        if (s.ringPulse != lastRingPulse) {
            host.sound.checkpoint(s.tourComplete)
            lastRingPulse = s.ringPulse
        }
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
        fun textAt(value: String, x: Float, y: Float, size: Float, alpha: Float = 1f, align: Paint.Align = Paint.Align.CENTER) {
            ink.color = ((alpha * 255).toInt().coerceIn(0, 255) shl 24) or 0xF4FAFF
            ink.textSize = size
            ink.textAlign = align
            c.drawText(value, x, y, ink)
            ink.textAlign = Paint.Align.CENTER
        }
        fun text(value: String, x: Float, y: Float, size: Float, alpha: Float = 1f) =
            textAt(value, x, y, size, alpha, Paint.Align.CENTER)
        fun pill(cx: Float, cy: Float, halfW: Float, halfH: Float, value: String, size: Float) {
            glass(cx - halfW, cy - halfH, cx + halfW, cy + halfH, halfH)
            text(value, cx, cy + size * .34f, size)
        }

        if (inLogbook) {
            val items = host.logbook.all()
            c.drawColor(0xE60A1420.toInt())
            glass(4f, 3f, 18f, 15f, 4.2f)
            stroke.color = 0xE8F4FAFF.toInt()
            stroke.strokeWidth = 1.15f
            shape.reset()
            shape.moveTo(12f, 6.8f); shape.lineTo(8.6f, 9.2f); shape.lineTo(12f, 11.6f)
            c.drawPath(shape, stroke)
            textAt("FLIGHT LOGBOOK", 22f, 10.8f, 4.4f, 1f, Paint.Align.LEFT)
            if (items.isNotEmpty()) {
                glass(w - 55f, 4f, w - 4f, 14.5f, 4.2f)
                text(if (confirmClear) "CONFIRM CLEAR" else "CLEAR HISTORY", w - 29.5f, 10.2f, 2.05f)
                if (confirmClear) text("Tap again to clear", w - 55f, 19f, 1.9f, .6f)
            }
            val totalMeters = items.sumOf { it.distanceMeters.toLong() }
            val bestAlt = items.maxOfOrNull { it.maxAltitude } ?: 0
            val cardW = (w - 16f) / 3f
            val xs = floatArrayOf(4f, 8f + cardW, 12f + 2f * cardW)
            val labels = arrayOf("FLIGHTS", "TOTAL DISTANCE", "BEST ALTITUDE")
            val values = arrayOf("${items.size}", distanceText(totalMeters.toInt()), "$bestAlt m")
            for (i in 0..2) {
                val x1 = xs[i]; val x2 = x1 + cardW
                glass(x1, 18f, x2, 31f, 4.5f)
                text(labels[i], (x1 + x2) / 2, 22.2f, 1.95f, .62f)
                text(values[i], (x1 + x2) / 2, 28.5f, 4.05f)
            }
            val listTop = 35f
            val listBottom = h - 4f
            val step = 14f
            val rowH = 12.5f
            if (items.isEmpty()) {
                val cx = w / 2
                val cy = h / 2 + 3f
                stroke.color = 0x80E4F2FF.toInt()
                stroke.strokeWidth = .75f
                shape.reset()
                shape.moveTo(cx - 38f, cy + 9f); shape.lineTo(cx - 25f, cy - 7f); shape.lineTo(cx - 14f, cy + 3f)
                shape.lineTo(cx - 2f, cy - 9f); shape.lineTo(cx + 14f, cy + 9f)
                c.drawPath(shape, stroke)
                c.drawLine(cx - 42f, cy + 10f, cx + 42f, cy + 10f, stroke)
                c.drawLine(cx - 28f, cy + 14f, cx + 6f, cy + 14f, stroke)
                c.drawLine(cx - 10f, cy + 18f, cx + 28f, cy + 18f, stroke)
                fill.color = 0xD9F4FAFF.toInt()
                c.save()
                c.translate(cx, cy - 6f)
                c.scale(1.5f, 1.5f)
                shape.reset()
                shape.moveTo(0f, -4.7f); shape.lineTo(1.15f, -1.7f); shape.lineTo(4.3f, .1f)
                shape.lineTo(4.3f, 1.1f); shape.lineTo(1.15f, .45f); shape.lineTo(1.15f, 2.9f)
                shape.lineTo(2.3f, 3.8f); shape.lineTo(2.3f, 4.5f); shape.lineTo(0f, 3.7f)
                shape.lineTo(-2.3f, 4.5f); shape.lineTo(-2.3f, 3.8f); shape.lineTo(-1.15f, 2.9f)
                shape.lineTo(-1.15f, .45f); shape.lineTo(-4.3f, 1.1f); shape.lineTo(-4.3f, .1f)
                shape.lineTo(-1.15f, -1.7f); shape.close()
                c.drawPath(shape, fill)
                c.restore()
                text("No flights recorded yet", cx, cy + 29f, 3.6f, .9f)
                text("Pause or finish a flight to save it here.", cx, cy + 35f, 2.5f, .62f)
            } else {
                val contentH = items.size * step - (step - rowH)
                val viewH = listBottom - listTop
                val maxScroll = maxOf(0f, contentH - viewH)
                logScroll = logScroll.coerceIn(0f, maxScroll)
                c.save()
                c.clipRect(4f, listTop, w - 4f, listBottom)
                var y = listTop - logScroll
                for (rec in items) {
                    if (y + rowH >= listTop - .5f && y <= listBottom + .5f) {
                        glass(4f, y, w - 4f, y + rowH, 4.2f)
                        stroke.color = 0xB0E4F2FF.toInt()
                        stroke.strokeWidth = .8f
                        c.drawCircle(11f, y + 6.2f, 3.8f, stroke)
                        fill.color = 0xE8F4FAFF.toInt()
                        shape.reset()
                        shape.moveTo(11f, y + 2.8f); shape.lineTo(11.9f, y + 6.4f); shape.lineTo(14.2f, y + 7.7f)
                        shape.lineTo(11.9f, y + 7.2f); shape.lineTo(11f, y + 9.2f); shape.lineTo(10.1f, y + 7.2f)
                        shape.lineTo(7.8f, y + 7.7f); shape.lineTo(10.1f, y + 6.4f); shape.close()
                        c.drawPath(shape, fill)
                        textAt(dateFormat.format(Date(rec.time)), 17.5f, y + 5.1f, 2.65f, .92f, Paint.Align.LEFT)
                        val detail = "${timeText(rec.duration)}  ·  ${distanceText(rec.distanceMeters)}  ·  ${rec.topSpeedKph} km/h  ·  ${rec.rings}/8 rings"
                        textAt(detail, 17.5f, y + 9.3f, 2.15f, .62f, Paint.Align.LEFT)
                        val badgeColor = when (rec.outcome) {
                            "Water impact" -> 0x2FA7D8
                            "Terrain impact" -> 0xC97C35
                            else -> 0x3C8FA6
                        }
                        fill.color = (0x60 shl 24) or badgeColor
                        box.set(w - 48f, y + 2.6f, w - 6f, y + 9.9f)
                        c.drawRoundRect(box, 3.2f, 3.2f, fill)
                        text(rec.outcome, w - 27f, y + 7.25f, 2.05f, .96f)
                    }
                    y += step
                }
                c.restore()
                if (maxScroll > 0f) {
                    val trackH = viewH
                    val thumbH = maxOf(4f, trackH * (viewH / contentH))
                    val thumbY = listTop + (trackH - thumbH) * (logScroll / maxScroll)
                    fill.color = 0x55FFFFFF
                    box.set(w - 3.2f, thumbY, w - 1.8f, thumbY + thumbH)
                    c.drawRoundRect(box, .7f, .7f, fill)
                }
            }
            c.restore()
            postInvalidateOnAnimation()
            return
        }

        // Exact reference gameplay layout: pause + speed top-left, altitude top-right.
        glass(3f, 4f, 16f, 19.5f, 4.2f)
        fill.color = 0xF4FAFF
        box.set(7f, 8.3f, 8.6f, 15.2f); c.drawRoundRect(box, .6f, .6f, fill)
        box.set(10.4f, 8.3f, 12f, 15.2f); c.drawRoundRect(box, .6f, .6f, fill)
        glass(22f, 4f, 66f, 19.5f, 5.4f)
        stroke.color = 0xE8F4FAFF.toInt()
        stroke.strokeWidth = .85f
        c.drawCircle(29.4f, 11.8f, 3.65f, stroke)
        c.drawLine(29.4f, 11.8f, 31.6f, 9.5f, stroke)
        textAt("SPEED", 36.6f, 8.9f, 2.1f, .62f, Paint.Align.LEFT)
        textAt("${s.speed}", 53.8f, 15.9f, 5f, 1f, Paint.Align.RIGHT)
        textAt("KM/H", 55.2f, 15.7f, 2.2f, .78f, Paint.Align.LEFT)
        fill.color = 0x22FFFFFF
        box.set(25f, 17.45f, 63f, 18.5f); c.drawRoundRect(box, .52f, .52f, fill)
        fill.color = 0xD9E4F2FF.toInt()
        box.set(25f, 17.45f, 25f + 38f * s.power.coerceIn(0f, 1f), 18.5f)
        c.drawRoundRect(box, .52f, .52f, fill)
        val al = w - 57f
        glass(al, 4f, w - 3f, 19.5f, 5.4f)
        shape.reset()
        shape.moveTo(al + 6.6f, 15.1f); shape.lineTo(al + 10.0f, 8.8f); shape.lineTo(al + 13.4f, 15.1f); shape.close()
        c.drawPath(shape, fill)
        textAt("ALTITUDE", al + 16.4f, 8.9f, 2.1f, .62f, Paint.Align.LEFT)
        textAt("${s.alt}", w - 15.6f, 15.9f, 5f, 1f, Paint.Align.RIGHT)
        textAt("M", w - 14.4f, 15.7f, 2.3f, .78f, Paint.Align.LEFT)

        // Small minimal flight reticle only.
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
            // One large circular directional joystick, bottom-left.
            val cx = 24f
            val cy = h - 23f
            fill.color = 0x660D1B2A
            c.drawCircle(cx, cy, 18f, fill)
            stroke.color = 0x99E4F2FF.toInt()
            stroke.strokeWidth = 1.05f
            c.drawCircle(cx, cy, 18f, stroke)
            fill.color = 0x20FFFFFF
            c.drawCircle(cx, cy, 14.2f, fill)
            fill.color = 0xE0F4FAFF.toInt()
            fun arrow(ax: Float, ay: Float) {
                val px = -ay
                val py = ax
                shape.reset()
                shape.moveTo(cx + ax * 17f, cy + ay * 17f)
                shape.lineTo(cx + ax * 12.5f + px * 2.6f, cy + ay * 12.5f + py * 2.6f)
                shape.lineTo(cx + ax * 12.5f - px * 2.6f, cy + ay * 12.5f - py * 2.6f)
                shape.close()
                c.drawPath(shape, fill)
            }
            arrow(0f, -1f); arrow(0f, 1f); arrow(-1f, 0f); arrow(1f, 0f)
            fill.color = 0xD0D5DCE2.toInt()
            c.drawCircle(cx + dx * 10.5f, cy + dy * 10.5f, 5.8f, fill)
            stroke.color = 0x66FFFFFF
            stroke.strokeWidth = .55f
            c.drawCircle(cx + dx * 10.5f, cy + dy * 10.5f, 5.8f, stroke)

            // Two vertically stacked circular UP and DOWN buttons, bottom-right.
            fun aircraftButton(bx: Float, by: Float, up: Boolean, label: String) {
                fill.color = 0x730D1B2A
                c.drawCircle(bx, by, 9.4f, fill)
                stroke.color = 0x9EE4F2FF.toInt()
                stroke.strokeWidth = .85f
                c.drawCircle(bx, by, 9.4f, stroke)
                c.save()
                c.translate(bx, by - 1.6f)
                if (!up) c.rotate(180f)
                shape.reset()
                shape.moveTo(0f, -4.4f); shape.lineTo(1.1f, -1.6f); shape.lineTo(4f, .1f)
                shape.lineTo(4f, 1f); shape.lineTo(1.1f, .4f); shape.lineTo(1.1f, 2.7f)
                shape.lineTo(2.15f, 3.55f); shape.lineTo(2.15f, 4.2f); shape.lineTo(0f, 3.45f)
                shape.lineTo(-2.15f, 4.2f); shape.lineTo(-2.15f, 3.55f); shape.lineTo(-1.1f, 2.7f)
                shape.lineTo(-1.1f, .4f); shape.lineTo(-4f, 1f); shape.lineTo(-4f, .1f)
                shape.lineTo(-1.1f, -1.6f); shape.close()
                fill.color = 0xF4FAFF
                c.drawPath(shape, fill)
                c.restore()
                text(label, bx, by + 6.2f, 2.0f, .92f)
            }
            aircraftButton(w - 19f, h - 37f, true, "UP")
            aircraftButton(w - 19f, h - 16f, false, "DOWN")
        } else {
            c.drawColor(0x76101C2B)
            if (s.tourBanner) {
                glass(w / 2 - 64f, h / 2 - 33f, w / 2 + 64f, h / 2 + 34f, 9f)
                text("TOUR COMPLETE", w / 2, h / 2 - 16f, 5.9f)
                text(timeText(s.tourTime.toInt()), w / 2, h / 2 - 4f, 4.4f, .88f)
                pill(w / 2, h / 2 + 10f, 27f, 6.1f, "RESTART", 3.6f)
                pill(w / 2, h / 2 + 25f, 27f, 6.1f, "KEEP FLYING", 3.35f)
            } else {
                glass(w / 2 - 68f, h / 2 - 42f, w / 2 + 68f, h / 2 + 39f, 9f)
                text(s.state, w / 2, h / 2 - 31f, 5.0f)
                pill(w / 2 + 47f, h / 2 - 31f, 15f, 4.8f, "LOGBOOK", 2.05f)
                if (s.state == "Paused") {
                    pill(w / 2 - 44f, h / 2 - 16f, 18f, 5f, if (host.scene.cockpit) "COCKPIT" else "CHASE", 2.05f)
                    val wi = host.scene.weatherIndex
                    pill(w / 2, h / 2 - 16f, 21f, 5f, Weather.names[wi].uppercase(Locale.US), 1.95f)
                    pill(w / 2 + 44f, h / 2 - 16f, 18f, 5f, if (host.sound.muted) "MUTED" else "SOUND", 2.05f)
                    pill(w / 2, h / 2 - 2f, 21f, 4.6f, "RESET TOUR", 2.35f)
                    pill(w / 2, h / 2 + 11f, 27f, 5.6f, "RESUME", 3.3f)
                    val ring = if (s.tourComplete) "TOUR COMPLETE" else
                        "RING ${(s.ring + 1).coerceAtMost(s.rings)}/${s.rings}  ${timeText(s.tourTime.toInt())}"
                    text(ring, w / 2, h / 2 + 35f, 2f, .55f)
                } else {
                    text("Flight saved to logbook", w / 2, h / 2 - 11f, 2.8f, .66f)
                }
                pill(w / 2, h / 2 + 25f, 27f, 5.6f, "RESTART", 3.3f)
            }
        }
        c.restore()
        postInvalidateOnAnimation()
    }

    private fun openLogbook() {
        release()
        inLogbook = true
        logScroll = 0f
        logStartY = 0f
        logStartScroll = 0f
        logDragging = false
        logMoved = false
        confirmClear = false
    }

    fun closeLogbook(): Boolean {
        if (!inLogbook) return false
        inLogbook = false
        confirmClear = false
        logDragging = false
        return true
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
        if (inLogbook) {
            val lx = (e.getX(index) - safeL) / u
            val ly = (e.getY(index) - safeT) / u
            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    if (lx < 21f && ly < 17f) {
                        closeLogbook()
                    } else if (lx > w - 56f && ly < 17f) {
                        if (host.logbook.all().isNotEmpty()) {
                            if (confirmClear) {
                                host.logbook.clear()
                                confirmClear = false
                                logScroll = 0f
                            } else confirmClear = true
                        }
                    } else {
                        logDragging = true
                        logMoved = false
                        logStartY = ly
                        logStartScroll = logScroll
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (logDragging) {
                        val d = logStartY - ly
                        if (abs(d) > 2f) logMoved = true
                        logScroll = logStartScroll + d
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> logDragging = false
            }
            return true
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            release()
            return true
        }
        val x = (e.getX(index) - safeL) / u
        val y = (e.getY(index) - safeT) / u
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val state = host.scene.info.state
            val completed = host.scene.info.tourBanner
            if (state.isNotEmpty()) {
                if (action == MotionEvent.ACTION_DOWN) {
                    if (completed) {
                        if (abs(x - w / 2) < 29 && abs(y - (h / 2 + 10)) < 8) {
                            release(); host.surface.queueEvent { host.scene.restart() }
                        } else if (abs(x - w / 2) < 29 && abs(y - (h / 2 + 25)) < 8) {
                            release(); host.surface.queueEvent { host.scene.togglePause() }
                        }
                    } else if (abs(x - (w / 2 + 47)) < 17 && abs(y - (h / 2 - 31)) < 8) {
                        openLogbook()
                    } else if (state == "Paused") {
                        when {
                            abs(x - (w / 2 - 44)) < 19 && abs(y - (h / 2 - 16)) < 8 -> {
                                release(); host.surface.queueEvent { host.scene.toggleCockpit() }
                            }
                            abs(x - w / 2) < 22 && abs(y - (h / 2 - 16)) < 8 -> {
                                release(); host.surface.queueEvent { host.scene.cycleWeather() }
                            }
                            abs(x - (w / 2 + 44)) < 19 && abs(y - (h / 2 - 16)) < 8 -> {
                                host.sound.toggleMute()
                            }
                            abs(x - w / 2) < 23 && abs(y - (h / 2 - 2)) < 8 -> {
                                release(); host.surface.queueEvent { host.scene.resetTour() }
                            }
                            abs(x - w / 2) < 29 && abs(y - (h / 2 + 11)) < 8 -> {
                                release(); host.surface.queueEvent { host.scene.togglePause() }
                            }
                            abs(x - w / 2) < 29 && abs(y - (h / 2 + 25)) < 8 -> {
                                release(); host.surface.queueEvent { host.scene.restart() }
                            }
                        }
                    } else if (abs(x - w / 2) < 29 && abs(y - (h / 2 + 25)) < 8) {
                        release(); host.surface.queueEvent { host.scene.restart() }
                    }
                }
                return true
            }
            if (x < 21 && y < 22) {
                release(); host.surface.queueEvent { host.scene.togglePause() }
                return true
            }
            val role = when {
                hypot(x - 24, y - h + 23) < 21 -> 1
                x > 22f && x < 66f && y > 4f && y < 20f -> 2
                abs(x - w + 19) < 15 &&
                    (abs(y - (h - 37)) < 12 || abs(y - (h - 16)) < 12) -> 3
                else -> null
            }
            if (role != null && role !in fingers.values) fingers[e.getPointerId(index)] = role
        }
        for (i in 0 until e.pointerCount) {
            val id = e.getPointerId(i)
            val up = (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) && i == index
            val px = (e.getX(i) - safeL) / u
            val py = (e.getY(i) - safeT) / u
            when (fingers[id]) {
                1 -> {
                    dx = if (up) 0f else ((px - 24) / 11).coerceIn(-1f, 1f)
                    dy = if (up) 0f else ((py - h + 23) / 11).coerceIn(-1f, 1f)
                }
                2 -> {
                    val power = ((18.8f - py) / 14.5f).toDouble().coerceIn(0.0, 1.0)
                    host.surface.queueEvent { host.scene.flight.power = power }
                }
                3 -> lift = if (up) 0 else if (py < h - 26.5f) 1 else -1
                else -> Unit
            }
            if (up) fingers.remove(id)
        }
        send()
        return true
    }
}
