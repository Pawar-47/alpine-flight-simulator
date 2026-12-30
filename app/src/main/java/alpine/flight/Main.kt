package alpine.flight

import android.annotation.TargetApi
import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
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
    val ink = Paint(3).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val fingers = mutableMapOf<Int, Int>()
    private var dx = 0f
    private var dy = 0f
    private var lift = 0
    private val u get() = min(height / 100f, width / 150f)

    override fun onDraw(c: Canvas) {
        c.scale(u, u)
        val w = width / u
        val h = height / u
        val s = host.scene.info

        fun badge(x: Float, y: Float, r: Float, label: String) {
            ink.color = 0xAB112339.toInt()
            c.drawRoundRect(x - r, y - 6, x + r, y + 6, 3f, 3f, ink)
            ink.color = -1
            ink.textSize = 4f
            c.drawText(label, x, y + 1.4f, ink)
        }

        badge(18f, 11f, 11f, "PAUSE")
        badge(51f, 11f, 20f, "${s.speed} KM/H")
        badge(w - 26, 11f, 19f, "${s.alt} M")
        if (s.state.isEmpty()) {
            ink.color = 0x88112339.toInt()
            c.drawCircle(24f, h - 23, 16f, ink)
            ink.color = -1
            c.drawCircle(24 + dx * 11, h - 23 + dy * 11, 5f, ink)
            badge(w - 19, h - 35, 12f, "CLIMB")
            badge(w - 19, h - 16, 12f, "DOWN")
            val x = w - 47
            ink.color = 0xAA112339.toInt()
            c.drawRoundRect(x - 5, h - 43, x + 5, h - 9, 5f, 5f, ink)
            ink.color = -1
            c.drawCircle(x, h - 13 - 26 * s.power, 4f, ink)
            badge(x, h - 51, 12f, "THR ${(100 * s.power).roundToInt()}%")
        } else {
            c.drawColor(0x55081424)
            badge(w / 2, h / 2 - 10, 24f, s.state)
            if (s.state == "Paused") badge(w / 2, h / 2 + 6, 18f, "RESUME")
            badge(w / 2, h / 2 + 22, 18f, "RESTART")
        }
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
        val w = width / u
        val h = height / u
        if (action == MotionEvent.ACTION_CANCEL) {
            release()
            return true
        }
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val x = e.getX(index) / u
            val y = e.getY(index) / u
            val state = host.scene.info.state
            if (state.isNotEmpty()) {
                if (action == MotionEvent.ACTION_DOWN && abs(x - w / 2) < 19) {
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
            if (action == MotionEvent.ACTION_DOWN && x < 31 && y < 20) {
                release()
                host.surface.queueEvent { host.scene.togglePause() }
                return true
            }
            val role = when {
                hypot(x - 24, y - h + 23) < 19 -> 1
                abs(x - w + 47) < 10 && y > h - 46 -> 2
                abs(x - w + 19) < 14 &&
                    (abs(y - (h - 35)) < 11 || abs(y - (h - 16)) < 11) -> 3
                else -> null
            }
            if (role != null && role !in fingers.values) fingers[e.getPointerId(index)] = role
        }
        for (i in 0 until e.pointerCount) {
            val id = e.getPointerId(i)
            val up = (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) && i == index
            val x = e.getX(i) / u
            val y = e.getY(i) / u
            when (fingers[id]) {
                1 -> {
                    dx = if (up) 0f else ((x - 24) / 11).coerceIn(-1f, 1f)
                    dy = if (up) 0f else ((y - h + 23) / 11).coerceIn(-1f, 1f)
                }
                2 -> {
                    val power = ((h - 13 - y) / 26).toDouble().coerceIn(0.0, 1.0)
                    host.surface.queueEvent { host.scene.flight.power = power }
                }
                3 -> lift = if (up) 0 else if (y < h - 25) 1 else -1
                else -> Unit
            }
            if (up) fingers.remove(id)
        }
        send()
        return true
    }
}
