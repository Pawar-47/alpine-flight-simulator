package alpine.flight

import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.*

class Scene(private val onFlightEnded: (FlightRecord) -> Unit = {}) : GLSurfaceView.Renderer {
    data class Info(
        val speed: Int, val alt: Int, val power: Float, val state: String, val z: Double,
        val ring: Int = 0, val rings: Int = Tour.COUNT, val tourTime: Float = 0f,
        val tourComplete: Boolean = false, val tourBanner: Boolean = false,
        val stalled: Boolean = false, val ringPulse: Int = 0,
        val x: Double = 0.0, val y: Double = 180.0, val heading: Float = 0f,
        val ringX: Float = 0f, val ringY: Float = 165f, val ringZ: Float = -600f
    )

    @Volatile var info = Info(234, 180, .6f, "", 0.0)
    @Volatile var fps = 60f
    @Volatile var qualityOverride = 0f
    @Volatile var frameCount = 0L
    var flight = Flight()
    @Volatile var last = 0L
    @Volatile var thermal = 0
    @Volatile var cockpit = false
    @Volatile var weatherIndex = 1
    private val weatherTarget = Weather.preset(1)
    private val weatherNow = Weather.preset(1)
    private var cameraBlend = 0f
    private val tour = Tour()
    private var tourBanner = false
    private var ringFlash = 0f
    private var sessionSeconds = 0f
    private var sessionDistance = 0f
    private var sessionMaxAlt = 180f
    private var sessionTopSpeed = 65f
    private var sessionRings = 0
    private var sessionRecorded = false

    private var yaw = 0.0
    private var tilt = 0.0
    private var spin = 0f
    private var time = 0f
    private var quality = .55f
    private var average = .0167
    private var sample = 0
    private val wake = Array(96) { FloatArray(7) }
    private var head = 0
    private var emitted = -1f
    private var wakeCount = 0

    fun toggleCockpit() {
        cockpit = !cockpit
    }

    fun cycleWeather() {
        weatherIndex = (weatherIndex + 1) % Weather.names.size
        Weather.preset(weatherIndex).copyInto(weatherTarget)
    }

    fun snapWeather(index: Int) {
        weatherIndex = index.mod(Weather.names.size)
        Weather.preset(weatherIndex).copyInto(weatherTarget)
        Weather.preset(weatherIndex).copyInto(weatherNow)
    }

    fun restart() {
        flight = Flight()
        last = 0L; yaw = 0.0; tilt = 0.0; spin = 0f; time = 0f; emitted = -1f; head = 0; wakeCount = 0
        wake.forEach { it.fill(0f) }
        tour.reset(); ringFlash = 0f; tourBanner = false
        cameraBlend = if (cockpit) 1f else 0f
        resetSession()
    }

    fun togglePause() {
        if (flight.state.isEmpty()) {
            record("Paused")
            flight.pause(); last = 0L
        } else if (flight.state == "Paused") {
            flight.pause(); last = 0L
            tourBanner = false
            resetSession()
        } else {
            flight.pause(); last = 0L
        }
    }

    fun pauseIfFlying() {
        if (flight.state.isEmpty()) togglePause()
    }

    fun resetTour() {
        tour.reset()
        ringFlash = 0f
        tourBanner = false
    }

    private fun resetSession() {
        sessionSeconds = 0f
        sessionDistance = 0f
        sessionMaxAlt = flight.y.toFloat()
        sessionTopSpeed = flight.speed.toFloat()
        sessionRings = 0
        sessionRecorded = false
    }

    private fun record(outcome: String) {
        if (sessionRecorded) return
        sessionRecorded = true
        if (sessionSeconds < 1f) return
        sessionRings = max(sessionRings, tour.current)
        onFlightEnded(
            FlightRecord(
                System.currentTimeMillis(), sessionSeconds.roundToInt().coerceAtLeast(1),
                sessionDistance.roundToInt(), sessionMaxAlt.roundToInt(),
                (sessionTopSpeed * 3.6f).roundToInt(), sessionRings, outcome
            )
        )
    }

    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val model = FloatArray(16)
    private val plane = FloatArray(16)
    private val camEye = FloatArray(4)
    private val camTarget = FloatArray(4)
    private val camUp = FloatArray(4)
    private val cockpitEye = FloatArray(4)
    private val cockpitTarget = FloatArray(4)
    private val cockpitUp = FloatArray(4)
    private val localEye = floatArrayOf(0f, .93f, -.35f, 1f)
    private val localTarget = floatArrayOf(0f, .68f, -11f, 1f)
    private val localUp = floatArrayOf(0f, 1f, 0f, 0f)
    private val mirror = FloatArray(16).apply { Matrix.setIdentityM(this, 0); this[5] = -1f }
    private val vpReflect = FloatArray(16)
    private val invProj = FloatArray(16)
    private val buffers = IntArray(28)
    private val counts = IntArray(28)
    private val vao = IntArray(1)
    private val postVao = IntArray(1)
    private val treeBuffers = intArrayOf(5, 19, 23, 24, 25)
    private val treeZones = 12
    private val treeZoneCounts = Array(5) { IntArray(12) }
    private val treeRootBuffers = IntArray(60)
    private var lakeMap = 0
    private var rockMap = 0
    private val frustum = Array(6) { FloatArray(4) }
    private val shadowFrustum = Array(6) { FloatArray(4) }
    private var cullX = 0f
    private var cullZ = 0f
    private val visTileI = IntArray(16)
    private val visTileJ = IntArray(16)
    private var program = 0
    private var shadowProgram = 0
    private var transform = 0
    private var camera = 0
    private var eye = 0
    private var clock = 0
    private var kind = 0
    private var detail = 0
    private var velocity = 0
    private var uLightVP = 0
    private var shadowMap = 0
    private var shadows = 0
    private var texel = 0
    private var detailMap = 0
    private var paintMap = 0
    private var reflectionMap = 0
    private var leafMap = 0
    private var uPlanar = 0
    private var uResolution = 0
    private var uPulse = 0
    private var uPlayer = 0
    private var compFlow = 0
    private var brightProgram = 0
    private var blurProgram = 0
    private var aoProgram = 0
    private var compositeProgram = 0
    private var brightMap = 0
    private var brightTexel = 0
    private var blurMap = 0
    private var blurDir = 0
    private var aoMap = 0
    private var aoTexel = 0
    private var aoInvProj = 0
    private var aoScale = 0
    private var brightScale = 0
    private var compScale = 0
    private var compAoOn = 0
    private var compDetail = 0
    private var reflUniform = 0
    private var compScene = 0
    private var compAo = 0
    private var compBloom = 0
    private var compTexel = 0
    private var compSpeed = 0
    private var uSun = 0
    private var uLightColor = 0
    private var uGlowColor = 0
    private var uSunPower = 0
    private var uSkyLow = 0
    private var uSkyHigh = 0
    private var uAmbient = 0
    private var uFog = 0
    private var uCloud = 0
    private var uWaves = 0
    private var uWater = 0
    private var uFogTint = 0
    private var sModel = 0
    private var sKind = 0
    private var sLightVP = 0
    private var sLeafMap = 0
    private var surfaceW = 1
    private var surfaceH = 1
    private val lightVP = FloatArray(16)
    private val lightView = FloatArray(16)
    private val lightProj = FloatArray(16)
    private val shadowFbo = IntArray(1)
    private val shadowTex = IntArray(1)
    private val shadowColor = IntArray(1)
    private val shadowSize = 1024
    private val sceneFbo = IntArray(1)
    private val sceneTex = IntArray(1)
    private val sceneDepth = IntArray(1)
    private val detailTex = IntArray(1)
    private val paintTex = IntArray(1)
    private val leafTex = IntArray(1)
    private val lakeTex = IntArray(1)
    private val rockTex = IntArray(1)
    private val patchNormalBuffer = IntArray(1)
    private val reflFbo = IntArray(1)
    private val reflTex = IntArray(1)
    private val reflDepth = IntArray(1)
    private val aoFbo = IntArray(1)
    private val aoTex = IntArray(1)
    private val bloomFboA = IntArray(1)
    private val bloomTexA = IntArray(1)
    private val bloomFboB = IntArray(1)
    private val bloomTexB = IntArray(1)
    private var sceneW = 0
    private var sceneH = 0
    private var targetW = 0
    private var targetH = 0
    private var reflW = 0
    private var reflH = 0
    private var reflVpW = 0
    private var reflVpH = 0
    private var reflScaleX = 1f
    private var reflScaleY = 1f
    private var reflValid = false
    private var aoW = 0
    private var aoH = 0
    private var bloomW = 0
    private var bloomH = 0
    private var shadowReady = false
    private var sceneReady = false
    private var reflReady = false
    private var postReady = false
    private val patchN = 60
    private val patchStep = 20f
    private val patchData = ByteBuffer.allocateDirect(patchN * patchN * 6 * 6 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val patchHeights = FloatArray((patchN + 1) * (patchN + 1))
    private val patchNormals = ByteBuffer.allocateDirect((patchN + 1) * (patchN + 1) * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var patchCenterX = 1e9f
    private var patchCenterZ = 1e9f
    private var patching = false
    private var pendingCenterX = 0f
    private var pendingCenterZ = 0f
    private var patchRow = 0
    private val trail = ByteBuffer.allocateDirect(96 * 12 * 24).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun makeDetailTexture(): ByteBuffer {
        val n = 1024
        val buf = ByteBuffer.allocateDirect(n * n * 4)
        fun hash(x: Int, y: Int, seed: Int): Float {
            var h = x * 1619 + y * 31337 + seed * 6971 + 1013
            h = (h shl 13) xor h
            h = h * (h * h * 15731 + 789221) + 1376312589
            return (h and 0x7fffffff).toFloat() / 2147483647f
        }
        fun tile(px: Float, py: Float, cells: Int, seed: Int): Float {
            val gx = px / n * cells
            val gy = py / n * cells
            val x0 = floor(gx).toInt()
            val y0 = floor(gy).toInt()
            val fx = gx - x0
            val fy = gy - y0
            fun c(ix: Int, iy: Int): Float {
                val wx = ((ix % cells) + cells) % cells
                val wy = ((iy % cells) + cells) % cells
                return hash(wx, wy, seed)
            }
            val sx = fx * fx * (3f - 2f * fx)
            val sy = fy * fy * (3f - 2f * fy)
            val a = c(x0, y0); val b = c(x0 + 1, y0)
            val d = c(x0, y0 + 1); val e = c(x0 + 1, y0 + 1)
            val top = a + (b - a) * sx
            val bot = d + (e - d) * sx
            return top + (bot - top) * sy
        }
        for (y in 0 until n) for (x in 0 until n) {
            val px = x.toFloat(); val py = y.toFloat()
            val r = .5f * tile(px, py, 4, 11) + .3f * tile(px, py, 11, 23) + .2f * tile(px, py, 31, 37)
            val strata = sin((py / n * 7f + tile(px, py, 5, 51) * 1.2f) * 2f * PI.toFloat())
            val g = .5f + .22f * strata + .28f * tile(px, py, 23, 67)
            val b = .58f * tile(px, py, 7, 71) + .42f * tile(px, py, 19, 83)
            buf.put((r.coerceIn(0f, 1f) * 255).toInt().toByte())
            buf.put((g.coerceIn(0f, 1f) * 255).toInt().toByte())
            buf.put((b.coerceIn(0f, 1f) * 255).toInt().toByte())
            buf.put(0xff.toByte())
        }
        buf.rewind()
        return buf
    }

    private fun makePaintTexture(): ByteBuffer {
        val n = 512
        val buf = ByteBuffer.allocateDirect(n * n * 4)
        fun hash(x: Int, y: Int, seed: Int): Float {
            var h = x * 1619 + y * 31337 + seed * 6971 + 1013
            h = (h shl 13) xor h
            h = h * (h * h * 15731 + 789221) + 1376312589
            return (h and 0x7fffffff).toFloat() / 2147483647f
        }
        fun tile(px: Float, py: Float, cells: Int, seed: Int): Float {
            val gx = px / n * cells
            val gy = py / n * cells
            val x0 = floor(gx).toInt()
            val y0 = floor(gy).toInt()
            val fx = gx - x0
            val fy = gy - y0
            fun c(ix: Int, iy: Int): Float {
                val wx = ((ix % cells) + cells) % cells
                val wy = ((iy % cells) + cells) % cells
                return hash(wx, wy, seed)
            }
            val sx = fx * fx * (3f - 2f * fx)
            val sy = fy * fy * (3f - 2f * fy)
            val a = c(x0, y0); val b = c(x0 + 1, y0)
            val d = c(x0, y0 + 1); val e = c(x0 + 1, y0 + 1)
            val top = a + (b - a) * sx
            val bot = d + (e - d) * sx
            return top + (bot - top) * sy
        }
        for (y in 0 until n) for (x in 0 until n) {
            val px = x.toFloat(); val py = y.toFloat()
            val grain = tile(px, py, 53, 11)
            val brushed = tile(px * 5f, py, 19, 29)
            val sc = (1f - abs(sin(px * .19f + py * .11f + tile(px, py, 8, 37) * 6.2831855f)))
            val scratches = sc * sc * sc * (brushed * .7f + .3f)
            val grime = .55f * tile(px, py, 5, 53) + .45f * tile(px, py, 17, 67)
            buf.put((grain.coerceIn(0f, 1f) * 255).toInt().toByte())
            buf.put((scratches.coerceIn(0f, 1f) * 255).toInt().toByte())
            buf.put((grime.coerceIn(0f, 1f) * 255).toInt().toByte())
            buf.put(0xff.toByte())
        }
        buf.rewind()
        return buf
    }

    private fun makeLeafTexture(): ByteBuffer {
        val n = 512
        val cell = n / 2
        val buf = ByteBuffer.allocateDirect(n * n * 4)
        val palettes = arrayOf(
            floatArrayOf(.032f, .12f, .038f, .10f, .27f, .10f),
            floatArrayOf(.055f, .19f, .05f, .19f, .41f, .12f),
            floatArrayOf(.18f, .22f, .045f, .55f, .46f, .12f),
            floatArrayOf(.026f, .10f, .048f, .08f, .22f, .125f)
        )
        val angleSets = arrayOf(
            floatArrayOf(-1.45f, -1.0f, -.5f, 0f, .5f, 1.0f, 1.45f),
            floatArrayOf(-1.55f, -1.16f, -.78f, -.39f, 0f, .39f, .78f, 1.16f, 1.55f),
            floatArrayOf(-1.05f, -.52f, 0f, .52f, 1.05f),
            floatArrayOf(-1.3f, -.78f, -.26f, .26f, .78f, 1.3f)
        )
        val dirXs = Array(4) { v -> FloatArray(angleSets[v].size) { sin(angleSets[v][it]) } }
        val dirYs = Array(4) { v -> FloatArray(angleSets[v].size) { cos(angleSets[v][it]) } }
        val lens = floatArrayOf(1.52f, 1.68f, 1.42f, 1.82f)
        val width0 = floatArrayOf(.06f, .10f, .045f, .072f)
        val widthT = floatArrayOf(.52f, .62f, .32f, .46f)
        val needleF = floatArrayOf(105f, 84f, 70f, 62f)
        val twigW = floatArrayOf(.032f, .038f, .028f, .034f)
        for (cy in 0 until 2) for (ly in 0 until cell) for (cx in 0 until 2) {
            val v = cy * 2 + cx
            val dirX = dirXs[v]; val dirY = dirYs[v]
            val pal = palettes[v]
            val len = lens[v]; val w0 = width0[v]; val wT = widthT[v]; val nf = needleF[v]; val tw = twigW[v]
            val py = (ly + .5f) / cell * 2f - 1f
            val qy = py + .82f
            val baseShade = .72f + .28f * ((py + 1f) * .5f).coerceIn(0f, 1f)
            for (lx in 0 until cell) {
                val px = (lx + .5f) / cell * 2f - 1f
                val qx = px
                var bestA = 0f
                var cr = pal[0]; var cg = pal[1]; var cb = pal[2]
                for (k in dirX.indices) {
                    val t = (qx * dirX[k] + qy * dirY[k]) / len
                    if (t > 0f && t < 1f) {
                        val lat = abs(qx * dirY[k] - qy * dirX[k])
                        val width = w0 + wT * t
                        if (lat < width) {
                            val shape = 1f - (lat / width) * (lat / width)
                            val needle = abs(sin(t * nf + lat * 58f + k * 2.1f))
                            val a = shape * (.34f + .66f * needle)
                            if (a > bestA) {
                                bestA = a
                                val tip = (t * .68f + needle * .32f).coerceIn(0f, 1f)
                                val shade = .82f + .30f * needle
                                cr = (pal[0] + (pal[3] - pal[0]) * tip) * shade
                                cg = (pal[1] + (pal[4] - pal[1]) * tip) * shade
                                cb = (pal[2] + (pal[5] - pal[2]) * tip) * shade
                            }
                        }
                        if (lat < tw * (1f - t * .55f)) {
                            val twig = (1f - t) * .95f
                            if (twig > bestA) { bestA = twig; cr = .25f; cg = .16f; cb = .085f }
                        }
                    }
                }
                buf.put((cr * baseShade).coerceIn(0f, 1f).times(255).toInt().toByte())
                buf.put((cg * baseShade).coerceIn(0f, 1f).times(255).toInt().toByte())
                buf.put((cb * baseShade).coerceIn(0f, 1f).times(255).toInt().toByte())
                buf.put((bestA.coerceIn(0f, 1f) * 255).toInt().toByte())
            }
        }
        buf.rewind()
        return buf
    }

    private fun makeLakeTexture(): ByteBuffer {
        val n = 512
        val buf = ByteBuffer.allocateDirect(n * n * 4)
        val span = (Valley.size * Valley.cell).toFloat()
        for (y in 0 until n) for (x in 0 until n) {
            val wx = (x + .5f) / n * span - span * .5f
            val wz = (y + .5f) / n * span - span * .5f
            val h = Valley.ground(wx.toDouble(), wz.toDouble()).toFloat()
            val depth = max(0f, -h)
            val r = sqrt((depth / 45f).coerceIn(0f, 1f))
            val g = (depth / 4f).coerceIn(0f, 1f)
            buf.put((r * 255).toInt().toByte())
            buf.put((g * 255).toInt().toByte())
            buf.put(0.toByte())
            buf.put(0xff.toByte())
        }
        buf.rewind()
        return buf
    }

    private fun makeRockTexture(): ByteBuffer {
        val n = 512
        val buf = ByteBuffer.allocateDirect(n * n * 4)
        fun hash(x: Int, y: Int, seed: Int): Float {
            var h = x * 1619 + y * 31337 + seed * 6971 + 1013
            h = (h shl 13) xor h
            h = h * (h * h * 15731 + 789221) + 1376312589
            return (h and 0x7fffffff).toFloat() / 2147483647f
        }
        fun tile(px: Float, py: Float, cells: Int, seed: Int): Float {
            val gx = px / n * cells
            val gy = py / n * cells
            val x0 = floor(gx).toInt()
            val y0 = floor(gy).toInt()
            val fx = gx - x0
            val fy = gy - y0
            fun c(ix: Int, iy: Int): Float {
                val wx = ((ix % cells) + cells) % cells
                val wy = ((iy % cells) + cells) % cells
                return hash(wx, wy, seed)
            }
            val sx = fx * fx * (3f - 2f * fx)
            val sy = fy * fy * (3f - 2f * fy)
            val a = c(x0, y0); val b = c(x0 + 1, y0)
            val d = c(x0, y0 + 1); val e = c(x0 + 1, y0 + 1)
            val top = a + (b - a) * sx
            val bot = d + (e - d) * sx
            return top + (bot - top) * sy
        }
        fun sstep(a: Float, b: Float, x: Float): Float {
            val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
        for (y in 0 until n) for (x in 0 until n) {
            val px = x.toFloat(); val py = y.toFloat()
            val warp = tile(px, py, 4, 17)
            val s = sin((py / n * 9f + tile(px, py, 3, 19) * 1.8f + tile(px, py, 7, 23) * .55f) * 2f * PI.toFloat())
            val strata = (.5f + .34f * s + .16f * (warp - .5f)).coerceIn(0f, 1f)
            val ridge1 = 1f - abs(2f * tile(px, py, 11, 53) - 1f)
            val ridge2 = 1f - abs(2f * tile(px, py, 29, 67) - 1f)
            val crack = max(sstep(.90f, .995f, ridge1), sstep(.94f, .995f, ridge2) * .8f)
            val mottle = (.5f * tile(px, py, 5, 71) + .3f * tile(px, py, 17, 83) + .2f * warp).coerceIn(0f, 1f)
            buf.put((strata * 255).toInt().toByte())
            buf.put((crack * 255).toInt().toByte())
            buf.put((mottle * 255).toInt().toByte())
            buf.put(0xff.toByte())
        }
        buf.rewind()
        return buf
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        sceneFbo[0] = 0; sceneTex[0] = 0; sceneDepth[0] = 0; sceneW = 0; sceneH = 0
        detailTex[0] = 0; paintTex[0] = 0; leafTex[0] = 0; lakeTex[0] = 0; rockTex[0] = 0
        patchNormalBuffer[0] = 0
        reflFbo[0] = 0; reflTex[0] = 0; reflDepth[0] = 0; reflW = 0; reflH = 0; reflReady = false
        aoFbo[0] = 0; aoTex[0] = 0; bloomFboA[0] = 0; bloomTexA[0] = 0
        bloomFboB[0] = 0; bloomTexB[0] = 0; aoW = 0; aoH = 0; bloomW = 0; bloomH = 0
        sceneReady = false; postReady = false
        counts.fill(0)
        patchCenterX = 1e9f; patchCenterZ = 1e9f
        patching = false; patchRow = 0
        val ok = IntArray(1)
        program = glCreateProgram()
        fun attach(type: Int, source: String) {
            val shader = glCreateShader(type)
            glShaderSource(shader, source); glCompileShader(shader)
            glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { glGetShaderInfoLog(shader) }
            glAttachShader(program, shader); glDeleteShader(shader)
        }
        attach(GL_VERTEX_SHADER, """#version 300 es
        precision highp float;
        precision highp int;
        layout(location=0) in vec3 pos;
        layout(location=1) in vec3 tint;
        layout(location=2) in vec4 root;
        layout(location=3) in vec3 vnormal;
        uniform mat4 vp,model,lightVP;
        uniform int kind;
        uniform vec3 eye;
        uniform float detail,clock;
        out vec3 color,world,local;
        out vec4 lightPos;
        out vec3 treePos;
        out vec3 treeRoot;
        out vec3 vertNormal;
        void main(){
          vec3 p=pos;
          if(kind==5){
            float h=clamp(pos.y/.82,0.,1.);
            vec3 rp=root.xyz;
            float hs=fract(sin(dot(rp.xz,vec2(12.9898,78.233)))*43758.5453);
            float hs2=fract(sin(dot(rp.zx,vec2(39.346,11.135)))*24634.6345);
            float ang=hs*6.2831853;
            float ca=cos(ang),sa=sin(ang);
            vec3 q=pos;
            q.xz=vec2(q.x*ca-q.z*sa,q.x*sa+q.z*ca);
            float sx=.78+.42*hs2;
            float sy=.84+.34*fract(hs*7.31);
            q.x*=sx;q.z*=sx;q.y*=sy;
            q.x+=q.y*(hs2-.5)*.10;
            q.z+=q.y*(hs-.5)*.10;
            p=rp+q*root.w;
            p.x+=sin(clock*1.7+rp.x*.07+rp.z*.03)*.018*root.w*h*h;
            p.z+=cos(clock*1.3+rp.x*.05)*.012*root.w*h*h;
            if(distance((model*vec4(rp,1.)).xyz,eye)>900.+detail*1800.)p=rp;
          }
          world=(model*vec4(p,1.)).xyz;
          treePos=(kind==5)?(model*vec4(root.xyz,1.)).xyz:world;
          treeRoot=(kind==5)?root.xyz:vec3(0.);
          lightPos=lightVP*vec4(world,1.);
          local=pos;color=tint;vertNormal=vnormal;
          gl_Position=vp*vec4(world,1.);
          if(kind==6)gl_Position.z=gl_Position.w*.999999;
        }
        """)
        attach(GL_FRAGMENT_SHADER, """#version 300 es
        precision highp float;
        precision highp int;
        in vec3 color,world,local;
        in vec4 lightPos;
        in vec3 treePos;
        in vec3 treeRoot;
        in vec3 vertNormal;
        uniform vec3 eye,velocity,player;
        uniform mat4 lightVP;
        uniform float clock,detail,texel,sunPower,ambient,fogDensity,cloudThreshold,waves,pulse,usePlanar;
        uniform vec2 resolution,reflScale;
        uniform int kind;
        uniform vec3 sun,lightColor,glowColor,skyLow,skyHigh,waterDeep,fogTint;
        uniform highp sampler2D shadowMap;
        uniform highp sampler2D detailMap;
        uniform highp sampler2D paintMap;
        uniform highp sampler2D leafMap;
        uniform highp sampler2D reflectionMap;
        uniform highp sampler2D lakeMap;
        uniform highp sampler2D rockMap;
        uniform bool shadows;
        out vec4 pixel;
        float lakeDepthAt(vec2 p){
          float r=texture(lakeMap,p/12288.+.5).r;
          return r*r*45.;
        }
        float sunShadow(vec3 n){
          if(!shadows)return 1.;
          vec3 p=lightPos.xyz/lightPos.w*.5+.5;
          if(p.x<.002||p.x>.998||p.y<.002||p.y>.998||p.z>1.)return 1.;
          float bias=.0004+.0016*(1.-max(dot(n,sun),0.));
          float s=0.;
          s+=step(p.z-bias,texture(shadowMap,p.xy+vec2(-.6,-.6)*texel).r);
          s+=step(p.z-bias,texture(shadowMap,p.xy+vec2(.6,.6)*texel).r);
          return s*.5;
        }
        float hash(vec3 p){p=fract(p*.1031);p+=dot(p,p.yzx+33.33);return fract((p.x+p.y)*p.z);}
        float noise(vec3 p){
          vec3 a=floor(p),b=fract(p);b=b*b*(3.-2.*b);
          vec3 x=vec3(1.,0.,0.);
          vec3 y=x.yxz;
          vec3 z=x.yzx;
          return mix(mix(mix(hash(a),hash(a+x),b.x),mix(hash(a+y),hash(a+x+y),b.x),b.y),
            mix(mix(hash(a+z),hash(a+x+z),b.x),mix(hash(a+y+z),hash(a+x+y+z),b.x),b.y),b.z);
        }
        vec3 sky(vec3 r){
          float mu=max(dot(r,sun),0.);
          float grad=pow(1.-clamp(r.y,0.,1.),2.8);
          vec3 c=mix(skyHigh,skyLow,clamp(grad+.08*(1.-smoothstep(0.,.25,r.y)),0.,1.));
          c+=glowColor*(pow(mu,6.)*.12+pow(mu,32.)*.24+pow(mu,180.)*.42);
          c+=lightColor*smoothstep(.9996,.99992,mu)*(1.8+.7*sunPower);
          c+=lightColor*pow(mu,1400.)*.35*sunPower;
          float lowSun=1.-smoothstep(.08,.40,sun.y);
          float az=max(dot(normalize(r.xz+vec2(1e-4)),normalize(sun.xz+vec2(1e-4))),0.);
          c+=glowColor*exp(-abs(r.y)*7.)*lowSun*pow(az,2.)*.22;
          c=mix(c,skyLow*.85,(1.-smoothstep(-.05,.12,r.y))*.5);
          return c;
        }
        vec3 skyClouds(vec3 r){
          vec3 c=sky(r);
          float alt=1050.;
          if(r.y>.015 && eye.y<alt){
            float t=(alt-eye.y)/r.y;
            if(t<4800.){
              vec2 p=eye.xz+r.xz*t;
              vec2 uv=p*.00042+vec2(clock*.0035,clock*.0012);
              float n1=texture(detailMap,uv).r;
              float n2=texture(detailMap,uv*2.63+vec2(17.3,9.1)+vec2(clock*.006,0.)).r;
              float shape=n1*.66+n2*.34;
              float lo=cloudThreshold*.95;
              float mask=smoothstep(lo,lo+.26,shape);
              mask*=smoothstep(.02,.15,r.y)*(1.-smoothstep(3200.,4600.,t));
              float lit=texture(detailMap,uv+sun.xz*.006).r;
              float shade=clamp(.50+(n1-lit)*2.0+(n2-.5)*.5,0.,1.1);
              vec3 litCol=mix(lightColor*1.02,glowColor*.85+.55*lightColor,pow(max(dot(r,sun),0.),4.)*.35);
              vec3 cloudCol=mix(skyHigh*.55+vec3(.15),litCol,clamp(shade+.15,0.,1.));
              cloudCol=mix(cloudCol,skyLow,(1.-smoothstep(.02,.3,r.y))*.45);
              c=mix(c,cloudCol,mask*.94);
            }
          }
          return c;
        }
        vec3 air(vec3 c,vec3 r,float dist){
          float T=1.;vec3 light=vec3(0.);
          int steps=clamp(int(2.+2.5*detail),2,4);
          float ds=min(dist,5800.)/float(steps);
          float mu=max(dot(r,sun),0.);
          float phase=pow(mu,8.)*.55+pow(mu,64.)*.45+.22;
          float jitter=fract(sin(dot(gl_FragCoord.xy,vec2(12.9898,78.233)))*43758.5453);
          for(int i=0;i<4;i++){
            if(i>=steps || T<.03)break;
            float t=(float(i)+.25+.5*jitter)*ds;
            vec3 p=eye+r*t;
            float h=exp(-abs(p.y-70.)*.013);
            float valley=exp(-max(p.y,0.)/110.);
            float layerMist=smoothstep(18.,120.,p.y)*(1.-smoothstep(120.,420.,p.y));
            vec3 wind=vec3(clock*.011,0.,clock*.004);
            float n=noise(p*vec3(.0021,.0068,.0021)+wind);
            float mist=smoothstep(.36,.8,n);
            float density=(.000055+h*(.00015+.00055*mist)+valley*(.00018+.00042*mist)+layerMist*mist*.00020)*fogDensity;
            float a=1.-exp(-density*ds);
            float sunN=detail>.75?noise((p+sun*120.)*.0032+wind*.7):n;
            float shade=clamp(.20+.44*clamp(n*.6+sunN*.4,0.,1.)+.34*smoothstep(.34,.76,sunN),0.,1.);
            float shaft=1.;
            if(detail>.8){
              vec4 lp=lightVP*vec4(p,1.);
              vec3 sc=lp.xyz/lp.w*.5+.5;
              if(sc.x>.01&&sc.x<.99&&sc.y>.01&&sc.y<.99&&sc.z<1.){
                float sb=.0012+.0035*(1.-mu);
                shaft=step(sc.z-sb,texture(shadowMap,sc.xy).r)*.55+.45;
              }
            }
            light+=T*a*(fogTint*ambient+lightColor*shade*phase*(.12+.88*shaft)*.45);T*=1.-a;
          }
          return c*T+light;
        }
        vec3 fogHaze(vec3 c,vec3 r,float dist,float hMeters){
          float hFade=exp(-max(hMeters,0.)/150.);
          float e=fogDensity*(.00020+.00026*hFade+.00010*exp(-max(eye.y,0.)/200.));
          float f=clamp(1.-exp(-dist*e),0.,.95);
          vec3 hz=mix(fogTint,skyLow,.62);
          hz+=lightColor*pow(max(dot(r,sun),0.),6.)*.16*ambient;
          return mix(c,hz,f);
        }
        vec4 terrain(vec3 p,vec3 n,vec3 baked){
          float ao=clamp(baked.r,0.,1.);
          float cavity=clamp(baked.g*2.-1.,-1.,1.);
          float macro=clamp(baked.b,0.,1.);
          vec3 dx=texture(detailMap,p.xz*.016).rgb;
          vec3 df=texture(detailMap,p.xz*.085).rgb;
          float flatness=smoothstep(.42,.78,n.y);
          vec3 an=abs(n);
          vec2 tuv=an.y>.5?p.xz:(an.x>an.z?p.zy:p.xy);
          vec3 rkA=texture(rockMap,tuv*.018).rgb;
          vec3 rkB=texture(rockMap,tuv*.067+vec2(.23,.41)).rgb;
          float cliff=1.-flatness;
          float grain=dx.g*.55+df.g*.30+df.b*.15;
          float up=n.y+grain*.16+rkA.b*cliff*.16;
          float stratum=.5+.5*sin(p.y*.095+rkA.r*7.4+macro*2.6+rkB.b*3.0);
          vec3 rockCol=mix(vec3(.17,.18,.195),vec3(.53,.53,.515),clamp(rkA.b*.55+rkB.b*.45,0.,1.));
          rockCol=mix(rockCol,vec3(.44,.365,.285),smoothstep(.58,.86,rkB.r)*.30);
          rockCol*=.64+.34*clamp(stratum+rkA.r*.15,0.,1.);
          rockCol*=1.-max(rkA.g,rkB.g*.8)*.62;
          rockCol=mix(rockCol,vec3(.34,.37,.34),smoothstep(.62,.9,dx.b)*.18+macro*.10);
          rockCol*=mix(.82,1.10,cavity*.7+.5);
          vec3 grass=mix(vec3(.03,.085,.026),vec3(.20,.275,.08),dx.r*.5+df.r*.5)*(.74+.32*macro);
          grass*=mix(.72,1.05,smoothstep(.15,.65,up));
          float grassMask=smoothstep(.58,.86,up)*(1.-smoothstep(330.,650.,p.y+dx.r*150.))*flatness;
          grassMask*=clamp(.30+macro*.95,0.,1.);
          float screeBand=smoothstep(.42,.62,up)*(1.-smoothstep(.70,.88,up));
          float screeMask=screeBand*(1.-grassMask)*(1.-smoothstep(620.,840.,p.y+df.r*90.));
          vec3 scree=mix(vec3(.22,.215,.20),vec3(.41,.39,.35),rkB.b)*(.78+.28*dx.r);
          vec3 c=mix(rockCol,scree,screeMask);
          c=mix(c,grass,grassMask);
          float shore=1.-smoothstep(1.2,12.,p.y);
          c=mix(c,vec3(.31,.27,.20)*(.62+.62*df.r),shore*.86);
          float gully=clamp(.5-baked.g,0.,.5)*2.;
          float snowLine=630.+macro*190.-(1.-n.y)*600.-gully*130.;
          float snowMask=smoothstep(snowLine-90.,snowLine+90.,p.y+rkA.b*170.+rkB.r*55.);
          snowMask*=smoothstep(.20,.72,n.y+(rkB.r-.5)*.22);
          snowMask*=smoothstep(.08,.42,flatness+gully*.35);
          vec3 snow=mix(vec3(.55,.66,.80),vec3(.95,.97,1.),clamp(df.b*.55+rkB.b*.45,0.,1.));
          c=mix(c,snow,snowMask);
          float frost=smoothstep(520.,760.,p.y+macro*120.-(1.-n.y)*300.)*.20*smoothstep(.3,.8,n.y);
          c=mix(c,vec3(.50,.56,.62),frost*(1.-snowMask));
          c*=mix(.86,1.07,macro);
          c*=mix(.80,1.,clamp(cavity*.5+.72,0.,1.));
          float rough=mix(.86,.48,snowMask);
          rough=mix(rough,.74,shore*.4);
          rough=mix(rough,.92,cliff*.5);
          rough=mix(rough,.88,(1.-grassMask)*(1.-snowMask)*.28);
          return vec4(c,rough);
        }
        vec3 pbr(vec3 n,vec3 v,vec3 l,vec3 albedo,float rough,float metal,vec3 radiance){
          float ndl=max(dot(n,l),0.);
          if(ndl<=0.)return vec3(0.);
          float ndv=max(dot(n,v),1e-4);
          vec3 h=normalize(v+l);
          float ndh=max(dot(n,h),0.);
          float vdh=max(dot(v,h),0.);
          float a=max(rough*rough,.0025);
          float a2=a*a;
          float d=ndh*ndh*(a2-1.)+1.;
          float D=a2/(3.14159*d*d);
          float k=a*.5;
          float G=(ndl/(ndl*(1.-k)+k))*(ndv/(ndv*(1.-k)+k));
          vec3 F0=mix(vec3(.04),albedo,metal);
          vec3 F=F0+(1.-F0)*pow(1.-vdh,5.);
          vec3 spec=F*D*G/max(4.*ndv*ndl,.001);
          vec3 diff=albedo*(1.-metal)/3.14159;
          return (diff+spec)*radiance*ndl;
        }
        vec3 grade(vec3 c){
          c=pow(max(c,vec3(0.)),vec3(.92));
          float l=dot(c,vec3(.2126,.7152,.0722));
          c=mix(vec3(l),c,1.04);
          return clamp(c,0.,1.);
        }
        void main(){
          vec3 r=normalize(world-eye);float dist=length(world-eye);
          vec3 n;
          if(kind==0)n=normalize(vertNormal);
          else n=normalize(cross(dFdx(world),dFdy(world)));
          if(usePlanar<-.5)n=-n;
          if(usePlanar<-.5 && kind!=6 && world.y<0.)discard;
          vec3 c=color;float alpha=1.;
          if(kind==1||kind==2||kind==3||kind==4||kind==13||kind==18||kind==22)alpha=.25;
          if(kind==6){ c=skyClouds(r);dist=5800.; }
          else if(kind==7){pixel=vec4(1.,.96,.92,color.r*(1.-abs(2.*color.g-1.)));return;}
          else if(kind==9){
            float n1=noise(vec3(world.x*.16,color.g*9.-clock*2.8+world.z*.05,world.z*.16));
            float flow=fract(color.g*8.-clock*2.5+sin(color.r*6.28)*.055+n1*.16);
            float foam=smoothstep(.06,.28,flow)*(1.-smoothstep(.55,.9,flow));
            vec3 water=mix(vec3(.24,.52,.66),vec3(.94,.98,1.),.18+foam*.78);
            water*=.68+.4*color.r;
            float spray=(1.-smoothstep(.82,1.,color.g))*(.35+.65*n1);
            water=mix(water,vec3(.88,.94,.97),spray*.55);
            pixel=vec4(grade(water),(.52+.4*foam)*(1.-smoothstep(.9,1.,color.g)));return;
          }
          else if(kind==10){
            vec2 p=world.xz;float t=clock;
            float depth=lakeDepthAt(p);
            if(depth<.01)discard;
            float fade=smoothstep(0.,9.,depth);
            float wv=waves*(.35+.65*fade);
            float distFade=1.-smoothstep(150.,1500.,dist);
            vec2 d1=vec2(.623,.782);
            vec2 d2=vec2(-.547,.837);
            vec2 d3=vec2(.925,-.380);
            vec2 d4=vec2(-.750,-.661);
            vec2 d5=vec2(.180,.984);
            float ph1=dot(p,d1)*.085-t*1.05;
            float ph2=dot(p,d2)*.135-t*1.45+1.3;
            float ph3=dot(p,d3)*.26+t*1.85+2.7;
            float ph4=dot(p,d4)*.47-t*2.55+4.1;
            float ph5=dot(p,d5)*.83+t*3.2+.6;
            float s1=sin(ph1),s2=sin(ph2),s3=sin(ph3),s4=sin(ph4);
            float c1=cos(ph1),c2=cos(ph2),c3=cos(ph3)*(.3+.7*distFade),c4=cos(ph4)*distFade,c5=cos(ph5)*distFade;
            vec2 slope=(d1*(c1*.085*.62)+d2*(c2*.135*.46)+d3*(c3*.26*.26)+
              d4*(c4*.47*.13)+d5*(c5*.83*.07))*(1.15*wv);
            vec2 ruv=p*.07+vec2(t*.021,t*.013);
            float h0=texture(detailMap,ruv).r;
            float hx=texture(detailMap,ruv+vec2(.006,0.)).r;
            float hz=texture(detailMap,ruv+vec2(0.,.006)).r;
            slope+=vec2(h0-hx,h0-hz)*(2.4*distFade*wv);
            float foamTex=texture(detailMap,p*.21+vec2(-t*.032,t*.024)).g;
            float waveH=s1*.46+s2*.30+s3*.18+s4*.10;
            float crest=smoothstep(.24,.72,waveH);
            float swash=.5+.5*sin(t*2.0-depth*7.5+s2*1.1);
            float band=smoothstep(.35,.75,swash*.65+foamTex*.35);
            float shore=1.-smoothstep(.04,1.6,depth);
            float shoreFoam=shore*band*(.55+.45*(1.-smoothstep(0.,1.2,depth)));
            float caps=smoothstep(.46,.86,waveH)*smoothstep(.95,1.6,waves)*.55;
            float foam=clamp(max(shoreFoam,caps),0.,1.);
            float wakeStrength=(1.-smoothstep(22.,150.,max(player.y,0.)))*clamp(length(velocity.xz)/45.,0.,1.);
            if(wakeStrength>.002){
              vec2 rel=world.xz-player.xz;
              float nearD=length(rel);
              vec2 flow=normalize(velocity.xz+vec2(1e-4));
              float behind=max(-dot(rel,flow),0.);
              float lateral=dot(rel,vec2(-flow.y,flow.x));
              float spread=3.+behind*.42;
              float arms=exp(-abs(abs(lateral)-spread)*.22)*exp(-behind*.025)*smoothstep(1.,14.,behind);
              float ring=sin(nearD*.28-clock*5.5)*exp(-nearD*.035)*smoothstep(2.,12.,nearD);
              float wake=(arms*.8+ring*.38)*wakeStrength;
              vec2 radial=normalize(rel+vec2(1e-4));
              slope-=radial*wake*.55;
              foam=clamp(max(foam,arms*wakeStrength*.82),0.,1.);
            }
            vec3 wn=normalize(vec3(-slope.x,1.,-slope.y));
            n=wn;
            vec3 refl=reflect(r,n);
            float fres=.02+.98*pow(1.-clamp(dot(-r,n),0.,1.),5.);
            float rs=max(dot(refl,sun),0.);
            float glint=(pow(rs,1400.)*2.8+pow(rs,320.)*.6+pow(rs,48.)*.10+pow(rs,8.)*.035)*sunPower;
            vec3 deepCol=mix(waterDeep*.5,waterDeep*1.18,.55+.45*s2);
            vec3 shallowCol=vec3(.075,.36,.36)*(.82+.18*ambient);
            deepCol=mix(deepCol,shallowCol,(1.-fade)*(1.-fade)*.82);
            deepCol+=vec3(.018,.07,.06)*crest*.5;
            vec3 rc;
            if(usePlanar>.5){
              vec2 suv=gl_FragCoord.xy/max(resolution,vec2(1.));
              vec2 ruv2=clamp(suv+n.xz*(.42*(.35+.65*distFade)),vec2(.004),vec2(.996));
              rc=pow(texture(reflectionMap,ruv2*reflScale).rgb,vec3(1.22));
            }else{
              rc=sky(refl);
              float ridge=1.-smoothstep(.02,.2,refl.y);
              rc=mix(rc,vec3(.10,.21,.18)+vec3(.42,.32,.22)*(1.-clamp(refl.y,0.,1.)),ridge*.74);
            }
            c=mix(deepCol,rc,fres*.90)+glint*lightColor*1.4;
            c=mix(c,vec3(.88,.94,.97)*(.85+.15*ambient),foam*.85);
            alpha=mix(.42,.96,smoothstep(0.,5.,depth));alpha=max(alpha,foam*.92);
          }
          else if(kind==12){
            if(dot(n,r)>0.)n=-n;
            float ndv=max(dot(n,-r),0.);
            float f=pow(1.-ndv,5.);
            vec3 refl=reflect(r,n);
            vec3 rc=sky(refl);
            float sp=max(dot(refl,sun),0.);
            float spec=pow(sp,420.)*sunPower*2.2+pow(sp,24.)*.22*sunPower;
            vec3 tint=mix(vec3(.02,.05,.075),rc,.22+.72*f);
            tint+=lightColor*spec+skyLow*f*.15;
            pixel=vec4(grade(tint),.20+.58*f);return;
          }
          else if(kind==14){
            vec3 e=color*(1.25+.25*sin(clock*4.+world.x));
            pixel=vec4(grade(e),.25);return;
          }
          else if(kind==11){
            vec3 glow=mix(vec3(.20,.82,1.),vec3(1.,.78,.25),pulse);
            float shimmer=.82+.18*sin(clock*5.+world.y*.08);
            glow*=shimmer*(.7+.35*max(dot(n,sun),0.));
            pixel=vec4(grade(air(glow,r,dist)),1.);return;
          }
          else if(kind==17){
            float rr=clamp(length(local.xy)/1.47,0.,1.);
            float ang=atan(local.y,local.x);
            float blade=.5+.5*sin(ang*3.+clock*55.);
            float ringA=1.-smoothstep(.08,1.,rr);
            float a=(1.-smoothstep(.05,1.,rr))*(.08+.18*blade*ringA);
            vec3 blurC=mix(vec3(.26,.28,.32),vec3(.55,.59,.64),blade*.55+rr*.35);
            pixel=vec4(grade(blurC),a);return;
          }
          else if(kind==23){
            float depth=lakeDepthAt(world.xz);
            if(depth<.06)discard;
            vec2 muv=world.xz*.0018+vec2(clock*.004,clock*.0012);
            float m1=texture(detailMap,muv).r;
            float m2=texture(detailMap,muv*2.6+vec2(.37,.11)-vec2(clock*.006,0.)).g;
            float wisp=smoothstep(.34,.74,m1*.64+m2*.36);
            float layerFade=smoothstep(14.,34.,world.y);
            float nearFade=smoothstep(8.,70.,dist);
            float edge=1.-smoothstep(240.,480.,dist);
            float a=wisp*smoothstep(.06,1.4,depth)*nearFade*edge*(.28-.11*layerFade)*clamp(fogDensity*.55,.25,1.15);
            vec3 mc=mix(fogTint,skyLow,.55)+lightColor*(.08+.12*wisp);
            mc*=.7+.3*ambient;
            pixel=vec4(grade(mc),a);return;
          }
          else{
            float rough=.75;float metal=0.;vec3 emissive=vec3(0.);
            if(kind==0){
              if(detail>.4){
                vec2 uv=world.xz*.016;
                float h0=texture(detailMap,uv).g;
                float hx=texture(detailMap,uv+vec2(.012,0.)).g;
                float hz=texture(detailMap,uv+vec2(0.,.012)).g;
                n=normalize(n+vec3(h0-hx,0.,h0-hz)*1.7);
              }
              vec4 surf=terrain(world,n,color);c=surf.rgb;rough=surf.a;
            }else if(kind==5){
              float th=fract(sin(dot(treeRoot.xz,vec2(12.9898,78.233)))*43758.5453);
              float th2=fract(sin(dot(treeRoot.zx,vec2(39.346,11.135)))*24634.6345);
              if(color.b<.02){
                vec2 luv=color.rg;
                if(fract(th*7.13)>.5)luv.x=1.-luv.x;
                if(fract(th2*5.7)>.5)luv.y=1.-luv.y;
                luv=vec2(floor(th*2.)*.5+clamp(luv.x,.015,.985)*.5,floor(th2*2.)*.5+clamp(luv.y,.015,.985)*.5);
                vec4 leaf=texture(leafMap,luv);
                if(leaf.a<.22)discard;
                n=normalize(vec3(world.x-treePos.x,.55+leaf.g*.25,world.z-treePos.z));
                vec3 leafVar=mix(vec3(.72,.86,.66),vec3(1.24,1.12,.88),fract(th*3.71))*(.84+.30*fract(th2*4.3));
                c=leaf.rgb*(.72+.38*leaf.g)*leafVar;
                rough=.66;
                emissive+=c*vec3(.22,.3,.08)*(.15+.45*max(dot(-r,sun),0.))*sunPower;
              }else{
                float bark=texture(paintMap,vec2(world.x+world.z,world.y)*.22).g;
                c*=.58+.55*texture(detailMap,world.xz*.37+world.y*.11).r+.22*texture(detailMap,world.xz*.11).g+.20*(bark-.5);
                c*=mix(.72,1.05,smoothstep(-.05,.7,local.y));
                rough=.84;
              }
            }else if(kind==16){
              vec3 an=abs(n);
              vec2 tuv=an.y>.5?world.xz:(an.x>an.z?world.zy:world.xy);
              vec3 rk=texture(rockMap,tuv*.13).rgb;
              vec3 rk2=texture(rockMap,tuv*.41+vec2(.2,.7)).rgb;
              float rg=texture(paintMap,world.xy*.19).r;
              c*=.55+.42*rk.b+.28*rk2.b+.25*(1.-max(rk.g,rk2.g))+.10*(rg-.5);
              rough=.9;
            }else if(kind==15){
              vec3 tex=texture(detailMap,world.xy*.12).rgb;
              vec3 pt=texture(paintMap,vec2(world.x+world.z,world.y)*.23).rgb;
              c*=.78+.24*tex.b+.12*pt.b;
              rough=color.b>color.r*.75?clamp(.74+(pt.r-.5)*.2,.45,.95):clamp(.65+(pt.g-.5)*.24,.4,.95);
              if(color.r>.88 && color.g>.62 && color.b<.58){
                emissive=vec3(1.,.62,.28)*(.55+.45*(1.-smoothstep(.6,1.1,sunPower)));
                c=vec3(.65,.42,.18);rough=.35;
              }
            }else if(kind==13 || kind==18){
              rough=.62;metal=.1;
              if(color.g>color.r*1.25 && color.g>.45)emissive=color*.85;
              if(color.r>color.g*1.35 && color.r>.55 && color.b<.35)emissive=color*.7;
            }else if(kind==22){
              metal=.88;
              float wear=texture(paintMap,local.xz*.70+vec2(local.y*.25,.17)).g;
              float grime=texture(paintMap,local.xz*.32+vec2(.11)).b;
              float micro=texture(detailMap,local.xz*.45+local.y*.13).b;
              if(color.r>color.b){
                float heat=smoothstep(-2.9,-2.1,local.z);
                c=mix(color*(.62+micro*.22),color+vec3(.16,.065,.018),heat*.78);
                c*=vec3(1.,1.-.12*heat,1.-.24*heat);
                rough=clamp(.34+heat*.22+wear*.20+grime*.10,.22,.82);
                c=mix(c,c*.72,smoothstep(.55,.9,grime)*.35);
              }else{
                c=color*(.72+.28*micro+.24*wear);
                rough=clamp(.24+wear*.16+grime*.12,.14,.52);
              }
            }else{
              rough=.20;metal=.04;
              if(color.b>color.r*1.04 && color.b>color.g*1.02 && color.r<.8){metal=.85;rough=.22;}
              else if(color.r<.26 && color.g<.28 && color.b<.32){metal=.55;rough=.32;}
              if(color.r>.7){
                float seam=abs(fract(local.x*1.2+.5)-.5);
                if(abs(local.x)>.75)c*=.69+.31*smoothstep(.002,.012,seam);
                else{
                  float ring=abs(fract(local.z*1.45+.5)-.5);
                  c*=.83+.17*smoothstep(.006,.028,ring);
                }
              }
              c*=.93+.12*texture(detailMap,local.xz*.27+local.y*.1).b;
              vec3 pt2=texture(paintMap,local.xz*.42+vec2(local.y*.31,0.)).rgb;
              float wear=smoothstep(.55,.95,pt2.g);
              float grime=smoothstep(.50,.90,pt2.b);
              c*=.90+.16*pt2.b+.05*(pt2.g-.5);
              if(metal>.5){
                rough=clamp(.22+(pt2.r-.5)*.08+wear*.13,.10,.42);
                c=mix(c,c*.80,grime*.20);
              }else{
                rough=clamp(.16+(pt2.r-.5)*.10+wear*.20,.10,.58);
                c=mix(c,c*.86,grime*.16);
              }
            }
            float vis=sunShadow(n);
            vec3 v=-r;
            vec3 radiance=lightColor*sunPower*vis*2.4;
            float bakedAO=kind==0?mix(.45,1.,clamp(color.r,0.,1.)):1.;
            float ao=kind==5?smoothstep(-.25,.6,local.y):(kind==0?mix(.55,1.,clamp(n.y,0.,1.))*bakedAO:1.);
            vec3 direct=pbr(n,v,sun,c,rough,metal,radiance);
            direct*=mix(.80,1.,bakedAO);
            vec3 refl=reflect(r,n);
            vec3 env=sky(refl);
            vec3 F0=mix(vec3(.04),c,metal);
            float fres=pow(1.-clamp(dot(n,v),0.,1.),5.);
            vec3 Fenv=F0+(max(vec3(1.-rough),F0)-F0)*fres;
            vec3 ambDiff=c*(1.-metal)*mix(vec3(.13,.15,.19),vec3(.46,.58,.78),n.y*.5+.5)*ambient*(.55+.45*ao)*1.05;
            vec3 ambSpec=env*Fenv*(1.-rough*.78)*(metal>.5?1.:.42)*ambient*ao*1.35;
            c=direct+ambDiff+ambSpec+emissive;
          }
          if(kind==5||kind==10){
            c=fogHaze(c,r,dist,world.y);
          }else if(kind==0){
            if(detail>.6)c=air(c,r,dist);else c=fogHaze(c,r,dist,world.y);
          }else if(kind==6||kind==11){
            if(detail>.6)c=air(c,r,dist);
          }
          pixel=vec4(grade(c),alpha);
        }
        """)
        glLinkProgram(program); glGetProgramiv(program, GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { glGetProgramInfoLog(program) }
        glUseProgram(program)
        fun uniform(name: String) = glGetUniformLocation(program, name)
        transform = uniform("model"); camera = uniform("vp"); eye = uniform("eye"); clock = uniform("clock")
        kind = uniform("kind"); detail = uniform("detail"); velocity = uniform("velocity")
        uLightVP = uniform("lightVP"); shadowMap = uniform("shadowMap"); shadows = uniform("shadows"); texel = uniform("texel")
        detailMap = uniform("detailMap"); uResolution = uniform("resolution"); uPulse = uniform("pulse")
        uSun = uniform("sun"); uLightColor = uniform("lightColor"); uGlowColor = uniform("glowColor")
        uSunPower = uniform("sunPower"); uSkyLow = uniform("skyLow"); uSkyHigh = uniform("skyHigh")
        uAmbient = uniform("ambient"); uFog = uniform("fogDensity"); uCloud = uniform("cloudThreshold")
        uWaves = uniform("waves"); uWater = uniform("waterDeep"); uFogTint = uniform("fogTint")
        paintMap = uniform("paintMap"); reflectionMap = uniform("reflectionMap")
        leafMap = uniform("leafMap"); uPlanar = uniform("usePlanar"); uPlayer = uniform("player")
        lakeMap = uniform("lakeMap"); rockMap = uniform("rockMap"); reflUniform = uniform("reflScale")

        val shadow = glCreateProgram()
        fun sAttach(type: Int, source: String) {
            val shader = glCreateShader(type)
            glShaderSource(shader, source); glCompileShader(shader)
            glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { glGetShaderInfoLog(shader) }
            glAttachShader(shadow, shader); glDeleteShader(shader)
        }
        sAttach(GL_VERTEX_SHADER, """#version 300 es
        precision highp float;
        layout(location=0) in vec3 pos;
        layout(location=1) in vec3 tint;
        layout(location=2) in vec4 root;
        uniform mat4 lightVP,model;
        uniform int kind;
        out vec3 vcol;
        out vec3 vroot;
        void main(){
          vec3 p=pos;
          if(kind==5){
            vec3 rp=root.xyz;
            float hs=fract(sin(dot(rp.xz,vec2(12.9898,78.233)))*43758.5453);
            float hs2=fract(sin(dot(rp.zx,vec2(39.346,11.135)))*24634.6345);
            float ang=hs*6.2831853;
            float ca=cos(ang),sa=sin(ang);
            vec3 q=pos;
            q.xz=vec2(q.x*ca-q.z*sa,q.x*sa+q.z*ca);
            float sx=.78+.42*hs2;
            float sy=.84+.34*fract(hs*7.31);
            q.x*=sx;q.z*=sx;q.y*=sy;
            q.x+=q.y*(hs2-.5)*.10;
            q.z+=q.y*(hs-.5)*.10;
            p=rp+q*root.w;
          }
          vcol=tint;
          vroot=root.xyz;
          gl_Position=lightVP*model*vec4(p,1.);
        }
        """)
        sAttach(GL_FRAGMENT_SHADER, """#version 300 es
        precision highp float;
        precision highp int;
        in vec3 vcol;
        in vec3 vroot;
        uniform highp sampler2D leafMap;
        uniform int kind;
        out vec4 pixel;
        void main(){
          if(kind==5 && vcol.b<.02){
            float hs=fract(sin(dot(vroot.xz,vec2(12.9898,78.233)))*43758.5453);
            float hs2=fract(sin(dot(vroot.zx,vec2(39.346,11.135)))*24634.6345);
            vec2 uv=vcol.rg;
            if(fract(hs*7.13)>.5)uv.x=1.-uv.x;
            if(fract(hs2*5.7)>.5)uv.y=1.-uv.y;
            uv=vec2(floor(hs*2.)*.5+clamp(uv.x,.015,.985)*.5,floor(hs2*2.)*.5+clamp(uv.y,.015,.985)*.5);
            if(texture(leafMap,uv).a<.22)discard;
          }
          pixel=vec4(1.);
        }
        """)
        glLinkProgram(shadow); glGetProgramiv(shadow, GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { glGetProgramInfoLog(shadow) }
        shadowProgram = shadow
        sLightVP = glGetUniformLocation(shadow, "lightVP")
        sModel = glGetUniformLocation(shadow, "model")
        sKind = glGetUniformLocation(shadow, "kind")
        sLeafMap = glGetUniformLocation(shadow, "leafMap")

        fun buildPost(vsSource: String, fsSource: String): Int {
            fun make(t: Int, src: String): Int {
                val sh = glCreateShader(t)
                glShaderSource(sh, src); glCompileShader(sh)
                glGetShaderiv(sh, GL_COMPILE_STATUS, ok, 0)
                check(ok[0] != 0) { glGetShaderInfoLog(sh) }
                return sh
            }
            val vsh = make(GL_VERTEX_SHADER, vsSource)
            val fsh = make(GL_FRAGMENT_SHADER, fsSource)
            val p = glCreateProgram()
            glAttachShader(p, vsh); glAttachShader(p, fsh); glLinkProgram(p)
            glGetProgramiv(p, GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { glGetProgramInfoLog(p) }
            glDeleteShader(vsh); glDeleteShader(fsh)
            return p
        }
        val postVS = """#version 300 es
        precision highp float;
        precision highp int;
        out vec2 uv;
        void main(){
          vec2 p=vec2((gl_VertexID==1)?3.:-1.,(gl_VertexID==2)?3.:-1.);
          uv=p*.5+.5;
          gl_Position=vec4(p,0.,1.);
        }
        """
        brightProgram = buildPost(postVS, """#version 300 es
        precision highp float;
        in vec2 uv;
        uniform highp sampler2D tex;
        uniform vec2 texel;
        uniform vec2 sceneScale;
        out vec4 pixel;
        void main(){
          vec2 t=uv*sceneScale;
          vec3 c=texture(tex,t+vec2(-.5,-.5)*texel).rgb;
          c+=texture(tex,t+vec2(.5,-.5)*texel).rgb;
          c+=texture(tex,t+vec2(-.5,.5)*texel).rgb;
          c+=texture(tex,t+vec2(.5,.5)*texel).rgb;
          c*=.25;
          float l=dot(c,vec3(.2126,.7152,.0722));
          float bright=smoothstep(.58,.92,l);
          vec3 hot=max(c-.78,vec3(0.))*1.8;
          pixel=vec4(c*bright+hot,1.);
        }
        """)
        blurProgram = buildPost(postVS, """#version 300 es
        precision highp float;
        in vec2 uv;
        uniform highp sampler2D tex;
        uniform vec2 dir;
        out vec4 pixel;
        void main(){
          vec3 c=texture(tex,uv).rgb*.227027;
          c+=(texture(tex,uv+dir*1.3846).rgb+texture(tex,uv-dir*1.3846).rgb)*.316216;
          c+=(texture(tex,uv+dir*3.2308).rgb+texture(tex,uv-dir*3.2308).rgb)*.070271;
          pixel=vec4(c,1.);
        }
        """)
        aoProgram = buildPost(postVS, """#version 300 es
        precision highp float;
        in vec2 uv;
        uniform highp sampler2D depthMap;
        uniform vec2 texel;
        uniform vec2 sceneScale;
        uniform mat4 invProj;
        out vec4 pixel;
        vec3 viewPos(vec2 t){
          float d=texture(depthMap,t*sceneScale).r;
          vec4 p=invProj*vec4(t*2.-1.,d*2.-1.,1.);
          return p.xyz/p.w;
        }
        void main(){
          vec3 c=viewPos(uv);
          float cd=-c.z;
          if(cd>4200.){pixel=vec4(1.,1.,1.,1.);return;}
          vec3 dx=viewPos(uv+vec2(texel.x,0.))-c;
          vec3 dy=viewPos(uv+vec2(0.,texel.y))-c;
          vec3 n=normalize(cross(dx,dy));
          if(n.z<0.)n=-n;
          float rot=fract(sin(dot(gl_FragCoord.xy,vec2(12.9898,78.233)))*43758.5453)*6.2831853;
          float occ=0.;
          float rp=clamp(750./max(cd,1.),3.,14.);
          for(int i=0;i<10;i++){
            float ang=rot+float(i)*2.39996;
            float rr=rp*(float(i%3)+1.)/3.;
            vec2 off=vec2(cos(ang),sin(ang))*rr*texel;
            vec3 s=viewPos(uv+off);
            vec3 v=s-c;
            float dist=length(v);
            if(dist>.02 && dist<7.5){
              float facing=max(dot(n,v/dist),0.);
              occ+=facing*(1.-smoothstep(0.,7.5,dist));
            }
          }
          float ao=1.-clamp(occ*.22,0.,.62);
          pixel=vec4(vec3(ao),1.);
        }
        """)
        compositeProgram = buildPost(postVS, """#version 300 es
        precision highp float;
        in vec2 uv;
        uniform highp sampler2D sceneTex;
        uniform highp sampler2D aoTex;
        uniform highp sampler2D bloomTex;
        uniform vec2 texel;
        uniform vec2 sceneScale;
        uniform vec2 flowDir;
        uniform float speedBlur;
        uniform float aoOn;
        uniform float postDetail;
        out vec4 pixel;
        vec3 sharpen(vec2 uv){
          vec2 t=uv*sceneScale;
          vec3 c=texture(sceneTex,t).rgb;
          if(postDetail<.55)return c;
          vec3 n=texture(sceneTex,t+vec2(0.,texel.y)).rgb;
          vec3 s=texture(sceneTex,t-vec2(0.,texel.y)).rgb;
          vec3 e=texture(sceneTex,t+vec2(texel.x,0.)).rgb;
          vec3 w=texture(sceneTex,t-vec2(texel.x,0.)).rgb;
          vec3 blur=(n+s+e+w)*.25;
          return clamp(c+(c-blur)*.55,0.,1.);
        }
        vec3 filmic(vec3 x){
          vec3 y=max(x,vec3(0.));
          return clamp((y*(2.51*y+.03))/(y*(2.43*y+.59)+.14),0.,1.);
        }
        void main(){
          vec4 centerTex=texture(sceneTex,uv*sceneScale);
          vec3 c=sharpen(uv);
          float planeMask=1.-smoothstep(.55,.92,centerTex.a);
          if(speedBlur>.01){
            vec2 dv=(uv-.5)*vec2(1.6,1.);
            float periphery=smoothstep(.08,.62,length(dv));
            vec2 radial=normalize(dv+vec2(1e-5))*periphery;
            vec2 dir=normalize(radial*1.15+flowDir*.85+vec2(1e-5));
            float stepSize=speedBlur*(.010+.024*(.18+.82*periphery));
            vec3 env=vec3(0.);
            float wsum=0.;
            for(int i=-1;i<=1;i++){
              vec4 sm=texture(sceneTex,clamp(uv+dir*float(i)*stepSize,vec2(.001),vec2(.999))*sceneScale);
              float w=smoothstep(.55,.92,sm.a);
              env+=sm.rgb*w; wsum+=w;
            }
            env/=max(wsum,.001);
            c=mix(c,env,(1.-planeMask)*clamp(speedBlur*1.15,0.,.88));
          }
          float ao=aoOn>.5?texture(aoTex,uv).r:1.;
          vec3 bloom=texture(bloomTex,uv).rgb;
          c*=mix(.64,1.,ao);
          c+=bloom*.85;
          c=filmic(c*1.02);
          float l=dot(c,vec3(.2126,.7152,.0722));
          c=mix(vec3(l),c,1.12);
          c*=mix(vec3(.985,1.,1.015),vec3(1.035,1.,.965),smoothstep(.22,.82,l));
          c=(c-.5)*1.04+.5;
          float vig=smoothstep(.35,1.05,length(uv-.5)*1.35);
          c*=mix(1.,.92,vig);
          float grain=(fract(sin(dot(gl_FragCoord.xy,vec2(12.9898,78.233)))*43758.5453)-.5)*.006;
          c+=grain;
          pixel=vec4(clamp(c,0.,1.),1.);
        }
        """)
        brightMap = glGetUniformLocation(brightProgram, "tex")
        brightTexel = glGetUniformLocation(brightProgram, "texel")
        brightScale = glGetUniformLocation(brightProgram, "sceneScale")
        blurMap = glGetUniformLocation(blurProgram, "tex")
        blurDir = glGetUniformLocation(blurProgram, "dir")
        aoMap = glGetUniformLocation(aoProgram, "depthMap")
        aoTexel = glGetUniformLocation(aoProgram, "texel")
        aoScale = glGetUniformLocation(aoProgram, "sceneScale")
        aoInvProj = glGetUniformLocation(aoProgram, "invProj")
        compScene = glGetUniformLocation(compositeProgram, "sceneTex")
        compAo = glGetUniformLocation(compositeProgram, "aoTex")
        compBloom = glGetUniformLocation(compositeProgram, "bloomTex")
        compTexel = glGetUniformLocation(compositeProgram, "texel")
        compSpeed = glGetUniformLocation(compositeProgram, "speedBlur")
        compFlow = glGetUniformLocation(compositeProgram, "flowDir")
        compScale = glGetUniformLocation(compositeProgram, "sceneScale")
        compAoOn = glGetUniformLocation(compositeProgram, "aoOn")
        compDetail = glGetUniformLocation(compositeProgram, "postDetail")

        glGenFramebuffers(1, shadowFbo, 0); glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo[0])
        glGenTextures(1, shadowTex, 0); glBindTexture(GL_TEXTURE_2D, shadowTex[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, shadowSize, shadowSize, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, null)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, shadowTex[0], 0)
        glGenRenderbuffers(1, shadowColor, 0); glBindRenderbuffer(GL_RENDERBUFFER, shadowColor[0])
        glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, shadowSize, shadowSize)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, shadowColor[0])
        glDrawBuffers(1, intArrayOf(GL_COLOR_ATTACHMENT0), 0)
        shadowReady = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE
        glBindFramebuffer(GL_FRAMEBUFFER, 0)

        glGenTextures(1, detailTex, 0)
        val tex = makeDetailTexture()
        glBindTexture(GL_TEXTURE_2D, detailTex[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1024, 1024, 0, GL_RGBA, GL_UNSIGNED_BYTE, tex)
        glGenerateMipmap(GL_TEXTURE_2D)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT)
        glGenTextures(1, paintTex, 0)
        val paint = makePaintTexture()
        glBindTexture(GL_TEXTURE_2D, paintTex[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 512, 512, 0, GL_RGBA, GL_UNSIGNED_BYTE, paint)
        glGenerateMipmap(GL_TEXTURE_2D)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT)
        glGenTextures(1, leafTex, 0)
        val leafPixels = makeLeafTexture()
        glBindTexture(GL_TEXTURE_2D, leafTex[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 512, 512, 0, GL_RGBA, GL_UNSIGNED_BYTE, leafPixels)
        glGenerateMipmap(GL_TEXTURE_2D)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glGenTextures(1, lakeTex, 0)
        val lakePixels = makeLakeTexture()
        glBindTexture(GL_TEXTURE_2D, lakeTex[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 512, 512, 0, GL_RGBA, GL_UNSIGNED_BYTE, lakePixels)
        glGenerateMipmap(GL_TEXTURE_2D)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT)
        glGenTextures(1, rockTex, 0)
        val rockPixels = makeRockTexture()
        glBindTexture(GL_TEXTURE_2D, rockTex[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 512, 512, 0, GL_RGBA, GL_UNSIGNED_BYTE, rockPixels)
        glGenerateMipmap(GL_TEXTURE_2D)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT)
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, detailTex[0])
        glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, paintTex[0])
        glActiveTexture(GL_TEXTURE4); glBindTexture(GL_TEXTURE_2D, leafTex[0])
        glActiveTexture(GL_TEXTURE5); glBindTexture(GL_TEXTURE_2D, lakeTex[0])
        glActiveTexture(GL_TEXTURE6); glBindTexture(GL_TEXTURE_2D, rockTex[0])
        glActiveTexture(GL_TEXTURE0)

        glClearColor(0f, 0f, 0f, 1f)
        glEnable(GL_DEPTH_TEST); glGenBuffers(buffers.size, buffers, 0)
        glGenVertexArrays(1, vao, 0); glGenVertexArrays(1, postVao, 0); glBindVertexArray(vao[0])
        val data = ByteBuffer.allocateDirect((Valley.size * Valley.size * 6 + 12) * 24).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fun vertex(x: Float, y: Float, z: Float, c: Int) {
            data.put(x).put(y).put(z).put(if (c < 0) -1f else (c shr 16) / 255f).put((c shr 8 and 255) / 255f).put((c and 255) / 255f)
        }
        fun upload(i: Int) {
            counts[i] = data.position() / 6; data.flip(); glBindBuffer(GL_ARRAY_BUFFER, buffers[i])
            glBufferData(GL_ARRAY_BUFFER, data.remaining() * 4, data, GL_STATIC_DRAW); data.clear()
        }
        fun land(i: Int, j: Int) {
            val h = Valley.node(i, j)
            val hl = Valley.node(i - 1, j); val hr = Valley.node(i + 1, j)
            val hd = Valley.node(i, j - 1); val hu = Valley.node(i, j + 1)
            val avg = (hl + hr + hd + hu) * .25f
            val ao = (1f - ((avg - h) / 34f).coerceIn(0f, .62f)).coerceIn(.28f, 1f)
            val cav = (((h - avg) / 26f).coerceIn(-1f, 1f) * .5f + .5f).coerceIn(0f, 1f)
            val wx = (i - 128) * 48f; val wz = (j - 128) * 48f
            val macro = (.5f + .22f * sin((wx * .0017 + sin((wz * .0013).toDouble()) * 2.0).toFloat()) +
                .22f * sin((wz * .0021 + wx * .0009).toDouble()).toFloat() + .06f * sin((h * .011).toDouble()).toFloat()).coerceIn(0f, 1f)
            val c = ((ao * 255f).roundToInt().coerceIn(0, 255) shl 16) or
                ((cav * 255f).roundToInt().coerceIn(0, 255) shl 8) or
                (macro * 255f).roundToInt().coerceIn(0, 255)
            vertex(wx, h, wz, c)
        }
        for (i in 0..255) for (j in 0..255) {
            land(i, j); land(i, j + 1); land(i + 1, j); land(i + 1, j); land(i, j + 1); land(i + 1, j + 1)
        }
        upload(0)
        // Smooth per-vertex terrain normals (buffer 27) for continuous mountain lighting.
        val nbuf = ByteBuffer.allocateDirect(Valley.size * Valley.size * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val inv2c = 1f / (2f * Valley.cell)
        for (j in 0 until Valley.size) for (i in 0 until Valley.size) {
            val hl = Valley.node(i - 1, j); val hr = Valley.node(i + 1, j)
            val hd = Valley.node(i, j - 1); val hu = Valley.node(i, j + 1)
            val dx = (hr - hl) * inv2c; val dz = (hu - hd) * inv2c
            val il = 1f / sqrt(dx * dx + 1f + dz * dz)
            nbuf.put(-dx * il).put(il).put(-dz * il)
        }
        nbuf.flip(); glBindBuffer(GL_ARRAY_BUFFER, buffers[27])
        glBufferData(GL_ARRAY_BUFFER, nbuf.remaining() * 4, nbuf, GL_STATIC_DRAW)
        glGenBuffers(1, patchNormalBuffer, 0)
        fun lake(i: Int, j: Int) = vertex(i * 6144f, 0f, j * 6144f, 0x26779d)
        lake(-1, -1); lake(-1, 1); lake(1, -1); lake(-1, 1); lake(1, 1); lake(1, -1); upload(10)

        fun shoreX(zSite: Float, side: Float): Float {
            for (i in 1..750) {
                val tx = side * i * 6f
                if (Valley.ground(tx.toDouble(), zSite.toDouble()) > 1.2) return tx
            }
            return 0f
        }
        fun tri(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cx: Float, cy: Float, cz: Float, c: Int) {
            vertex(ax, ay, az, c); vertex(bx, by, bz, c); vertex(cx, cy, cz, c)
        }
        fun quad(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cx: Float, cy: Float, cz: Float, dx: Float, dy: Float, dz: Float, c: Int) {
            tri(ax, ay, az, bx, by, bz, cx, cy, cz, c); tri(ax, ay, az, cx, cy, cz, dx, dy, dz, c)
        }
        fun box(cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float, c: Int) {
            val x0 = cx - hx; val x1 = cx + hx; val y0 = cy - hy; val y1 = cy + hy; val z0 = cz - hz; val z1 = cz + hz
            quad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, c)
            quad(x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, c)
            quad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, c)
            quad(x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, c)
            quad(x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, c)
            quad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, c)
        }
        fun roof(cx: Float, cy: Float, cz: Float, hx: Float, hz: Float, rise: Float, c: Int) {
            val x0 = cx - hx; val x1 = cx + hx; val z0 = cz - hz; val z1 = cz + hz; val ry = cy + rise
            quad(x0, cy, z0, x0, cy, z1, cx, ry, z1, cx, ry, z0, c)
            quad(x1, cy, z0, cx, ry, z0, cx, ry, z1, x1, cy, z1, c)
            tri(x0, cy, z0, cx, ry, z0, x1, cy, z0, c)
            tri(x0, cy, z1, x1, cy, z1, cx, ry, z1, c)
            quad(x0, cy, z0, x1, cy, z0, x1, cy, z1, x0, cy, z1, 0x3d3936)
        }

        val red = 0xf31331; val white = 0xf8faff; val dark = 0x192333
        fun shell(x: Float, y: Float, z: Float, w: Float, h: Float, l: Float, c: Int, taper: Float = 0f) {
            fun p(i: Int, j: Int) {
                val a = i * PI / 18; val b = j * PI / 32; val radius = (sin(a) * (1 - taper * cos(a))).toFloat()
                vertex(x + w * radius * cos(b).toFloat(), y + h * radius * sin(b).toFloat(), z + l * cos(a).toFloat(), c)
            }
            for (i in 0..17) for (j in 0..63) { p(i, j); p(i + 1, j); p(i, j + 1); p(i, j + 1); p(i + 1, j); p(i + 1, j + 1) }
        }
        fun foil(start: Float, end: Float, z: Float, chord: Float, y: Float, c: Int) {
            for (side in listOf(-1f, 1f)) {
                fun p(d: Float, j: Int) {
                    val a = j * PI / 16; val f = 1f - .058f * d
                    vertex(side * d, y + .034f * d + .105f * chord * f * sin(a).toFloat(), z + .055f * d + chord * f * cos(a).toFloat(), c)
                }
                for (j in 0..31) { p(start, j); p(end, j); p(start, j + 1); p(start, j + 1); p(end, j); p(end, j + 1) }
                for (j in 0..31) { p(end, j); p(end, j + 1); p(end, 0) }
            }
        }

        // Detailed aircraft body.
        shell(0f, 0f, .32f, .59f, .595f, 3.89f, white, .53f)
        shell(0f, .5f, -.72f, .53f, .58f, .05f, white)
        shell(0f, .1f, 2.54f, .235f, .34f, 1.6f, red, .38f)
        shell(0f, .71f, 3.42f, .078f, 1.06f, .57f, red)
        shell(0f, 0f, -3.28f, .41f, .41f, .18f, 0x2a3038)
        foil(.32f, 1.29f, -.52f, .92f, -.2f, red)
        foil(1.29f, 5.05f, -.52f, .92f, -.2f, white)
        foil(5.05f, 5.85f, -.52f, .92f, -.2f, red)
        foil(.08f, 2.54f, 3.04f, .47f, .11f, red)
        for (side in listOf(-1f, 1f)) {
            shell(side * 1.32f, -.63f, -.33f, .052f, .56f, .07f, 0xbfc5cb)
            shell(side * 1.32f, -1.14f, -.33f, .116f, .29f, .29f, dark)
            shell(side * 1.32f, -1.14f, -.33f, .126f, .13f, .13f, 0xa8b0bd)
            shell(side * .51f, .02f, -.6f, .13f, .065f, 1.98f, red)
            shell(side * .38f, -.32f, -2.9f, .055f, .055f, .24f, 0x484b50)
        }
        box(0f, 1.01f, .95f, .016f, .17f, .016f, dark)
        shell(0f, -.33f, 3.45f, .07f, .17f, .17f, dark)
        shell(0f, 0f, -3.86f, .125f, .125f, .17f, 0xd2d8df)
        box(0f, .78f, -2.45f, .012f, .20f, .012f, dark)
        box(2.70f, -.27f, -.12f, .018f, .018f, .44f, 0x2a3038)
        shell(0f, 0f, -3.45f, .26f, .26f, .39f, red); upload(1)

        // Separate transparent canopy shell.
        shell(0f, .5f, -.81f, .512f, .56f, 1.44f, 0x24465a, .24f); upload(12)

        // Cockpit interior visible through the canopy and from the cockpit camera.
        box(0f, .30f, -.55f, .40f, .10f, 1.10f, 0x171e27)
        box(0f, .74f, -1.52f, .42f, .19f, .15f, 0x111820)
        box(0f, .94f, -1.44f, .43f, .045f, .21f, 0x0a0f15)
        box(-.26f, .78f, -1.345f, .095f, .06f, .025f, 0x2bd9c0)
        box(0f, .79f, -1.34f, .11f, .07f, .025f, 0x1e6c82)
        box(.26f, .78f, -1.345f, .095f, .06f, .025f, 0xf0a23a)
        box(-.35f, .47f, -.62f, .055f, .085f, .55f, 0x1d242d)
        box(.35f, .47f, -.62f, .055f, .085f, .55f, 0x1d242d)
        box(0f, .43f, .16f, .24f, .11f, .24f, 0x3a2a24)
        box(0f, .76f, .34f, .24f, .34f, .075f, 0x3a2a24)
        box(-.43f, .66f, -1.30f, .022f, .11f, .04f, 0x1a222c)
        box(.43f, .66f, -1.30f, .022f, .11f, .04f, 0x1a222c); upload(13)

        // Animated control yoke with its pivot at the local origin.
        box(0f, -.14f, 0f, .032f, .17f, .032f, 0x202832)
        box(0f, 0f, 0f, .21f, .034f, .034f, 0x252e3a)
        box(0f, .02f, 0f, .055f, .04f, .05f, 0x3b4654); upload(18)

        // Engine intake lip and heat-stained exhaust stubs use their own worn-metal material.
        shell(0f, -.04f, -3.36f, .37f, .37f, .075f, 0x5b6b7a)
        shell(-.42f, -.31f, -2.52f, .055f, .055f, .38f, 0x6b4b3d)
        shell(.42f, -.31f, -2.52f, .055f, .055f, .38f, 0x6b4b3d); upload(22)

        // Navigation, beacon and landing lights.
        shell(-5.87f, -.06f, -.47f, .045f, .045f, .045f, 0xff3b3b)
        shell(5.87f, -.06f, -.47f, .045f, .045f, .045f, 0x36ff84)
        shell(0f, 1.81f, 3.42f, .045f, .045f, .045f, 0xff4a4a)
        shell(0f, -.23f, -3.72f, .052f, .052f, .052f, 0xfff2cc); upload(14)

        shell(0f, 0f, 0f, .087f, 1.48f, .04f, dark); upload(2)
        for (j in 0..35) {
            val a0 = j * 2 * PI / 36; val a1 = (j + 1) * 2 * PI / 36
            vertex(0f, 0f, 0f, 0xffffff)
            vertex(cos(a0).toFloat() * 1.47f, sin(a0).toFloat() * 1.47f, 0f, 0xffffff)
            vertex(cos(a1).toFloat() * 1.47f, sin(a1).toFloat() * 1.47f, 0f, 0xffffff)
        }
        upload(17)
        foil(3.12f, 5.04f, .07f, .14f, -.19f, white); upload(3)
        foil(.2f, 2.4f, .07f, .12f, .13f, red); upload(4)

        // Two detailed instanced conifer shapes: bark trunk, limbs and alpha-tested bough cards.
        fun treeCylinder(y0: Float, y1: Float, r0: Float, r1: Float, sides: Int, c: Int) {
            for (s in 0 until sides) {
                val a0 = s * 2 * PI / sides; val a1 = (s + 1) * 2 * PI / sides
                val x00 = cos(a0).toFloat() * r0; val z00 = sin(a0).toFloat() * r0
                val x01 = cos(a1).toFloat() * r0; val z01 = sin(a1).toFloat() * r0
                val x10 = cos(a0).toFloat() * r1; val z10 = sin(a0).toFloat() * r1
                val x11 = cos(a1).toFloat() * r1; val z11 = sin(a1).toFloat() * r1
                tri(x00, y0, z00, x10, y1, z10, x01, y0, z01, c)
                tri(x01, y0, z01, x10, y1, z10, x11, y1, z11, c)
            }
        }
        fun limb(bx: Float, by: Float, bz: Float, tx: Float, ty: Float, tz: Float, r0: Float, r1: Float, c: Int) {
            val dx = tx - bx; val dy = ty - by; val dz = tz - bz
            val len = sqrt(dx * dx + dy * dy + dz * dz)
            if (len < .0001f) return
            val ax = dx / len; val ay = dy / len; val az = dz / len
            var ux = -az; var uy = 0f; var uz = ax
            if (abs(ay) > .9f) { ux = 0f; uy = az; uz = -ay }
            val ul = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(.0001f)
            ux /= ul; uy /= ul; uz /= ul
            val vx = ay * uz - az * uy; val vy = az * ux - ax * uz; val vz = ax * uy - ay * ux
            for (s in 0..2) {
                val a0 = s * 2 * PI / 3; val a1 = (s + 1) * 2 * PI / 3
                val c0 = cos(a0).toFloat(); val s0 = sin(a0).toFloat()
                val c1 = cos(a1).toFloat(); val s1 = sin(a1).toFloat()
                val ox0 = ux * c0 + vx * s0; val oy0 = uy * c0 + vy * s0; val oz0 = uz * c0 + vz * s0
                val ox1 = ux * c1 + vx * s1; val oy1 = uy * c1 + vy * s1; val oz1 = uz * c1 + vz * s1
                tri(bx + ox0 * r0, by + oy0 * r0, bz + oz0 * r0, tx + ox0 * r1, ty + oy0 * r1, tz + oz0 * r1,
                    bx + ox1 * r0, by + oy1 * r0, bz + oz1 * r0, c)
                tri(bx + ox1 * r0, by + oy1 * r0, bz + oz1 * r0, tx + ox0 * r1, ty + oy0 * r1, tz + oz0 * r1,
                    tx + ox1 * r1, ty + oy1 * r1, tz + oz1 * r1, c)
            }
        }
        fun leafVertex(x: Float, y: Float, z: Float, u: Float, v: Float) {
            val cc = ((u.coerceIn(0f, 1f) * 255).roundToInt() shl 16) or
                ((v.coerceIn(0f, 1f) * 255).roundToInt() shl 8)
            vertex(x, y, z, cc)
        }
        fun leafCard(ox: Float, oy: Float, oz: Float, ax: Float, ay: Float, az: Float,
                     sx: Float, sy: Float, sz: Float, halfW: Float) {
            val b0x = ox - sx * halfW; val b0y = oy - sy * halfW; val b0z = oz - sz * halfW
            val b1x = ox + sx * halfW; val b1y = oy + sy * halfW; val b1z = oz + sz * halfW
            val t0x = ox + ax - sx * halfW; val t0y = oy + ay - sy * halfW; val t0z = oz + az - sz * halfW
            val t1x = ox + ax + sx * halfW; val t1y = oy + ay + sy * halfW; val t1z = oz + az + sz * halfW
            leafVertex(b0x, b0y, b0z, 0f, 0f); leafVertex(b1x, b1y, b1z, 1f, 0f); leafVertex(t1x, t1y, t1z, 1f, 1f)
            leafVertex(b0x, b0y, b0z, 0f, 0f); leafVertex(t1x, t1y, t1z, 1f, 1f); leafVertex(t0x, t0y, t0z, 0f, 1f)
        }
        fun buildTree(tiers: Int, cards: Int, yStart: Float, tierStep: Float, radial: Float, up: Float,
                      len0: Float, lenStep: Float, width0: Float, widthStep: Float,
                      trunkH: Float, trunkR: Float, droop: Float, limbs: Int, barkColor: Int) {
            treeCylinder(-.09f, trunkH, trunkR, .014f, 6, barkColor)
            val al = sqrt(radial * radial + up * up).coerceAtLeast(.001f)
            for (i in 0 until limbs) {
                val a = 2.2 * i + 1.0
                val y = yStart + i * tierStep * .85f
                val l = len0 * .82f - i * lenStep
                val rx = cos(a).toFloat(); val rz = sin(a).toFloat()
                val bx = rx * radial / al * l; val by = up / al * l - droop * l; val bz = rz * radial / al * l
                limb(0f, y, 0f, bx, y + by, bz, .018f * trunkR / .058f, .006f, barkColor)
            }
            for (i in 0 until tiers) {
                val y = yStart + i * tierStep
                val l = (len0 - i * lenStep).coerceAtLeast(.08f)
                val halfW = ((width0 - i * widthStep) * .5f).coerceAtLeast(.04f)
                for (j in 0 until cards) {
                    val a = j * 2.0 * PI / cards + i * .67
                    val rx = cos(a).toFloat(); val rz = sin(a).toFloat()
                    val tx = -rz; val tz = rx
                    val ax = rx * radial / al * l; val ay = up / al * l - droop * l; val az = rz * radial / al * l
                    val cx = -tz * ay; val cy = tz * ax - tx * az; val cz = tx * ay
                    val cl = sqrt(cx * cx + cy * cy + cz * cz).coerceAtLeast(.001f)
                    leafCard(rx * .03f, y, rz * .03f, ax, ay, az, cx / cl, cy / cl, cz / cl, halfW)
                }
            }
        }
        // Five distinct conifer architectures: narrow alpine spruce, broad fir, tall
        // exposed-trunk pine, sparse mountain larch and a weathered snag.
        buildTree(5, 4, .09f, .145f, .52f, .80f, .34f, .036f, .56f, .08f, .66f, .058f, .05f, 2, 0x533726); upload(5)
        buildTree(4, 4, .12f, .165f, .98f, .44f, .46f, .05f, .76f, .11f, .58f, .072f, .02f, 2, 0x4e3524); upload(19)
        buildTree(4, 3, .42f, .155f, .86f, .52f, .42f, .038f, .54f, .085f, .92f, .076f, .0f, 2, 0x61422e); upload(23)
        buildTree(5, 3, .16f, .14f, .70f, .62f, .32f, .034f, .46f, .07f, .68f, .05f, .06f, 2, 0x5a402c); upload(24)
        buildTree(2, 2, .74f, .13f, 1.05f, .36f, .34f, .05f, .50f, .10f, .98f, .095f, .04f, 3, 0x64513f); upload(25)
        shell(0f, 0f, 0f, 4000f, 4000f, 4000f, white); upload(6)
        // Layered lake mist sheets (drawn with kind 23).
        quad(-1300f, 6f, -6144f, 1300f, 6f, -6144f, 1300f, 6f, 6144f, -1300f, 6f, 6144f, 0xffffff)
        quad(-1300f, 38f, -6144f, 1300f, 38f, -6144f, 1300f, 38f, 6144f, -1300f, 38f, 6144f, 0xffffff)
        upload(26)

        // Tour beacon torus in the local XY plane.
        fun ringPoint(i: Int, j: Int) {
            val u = i * 2 * PI / 40
            val v = j * 2 * PI / 6
            val rr = 1f + .06f * cos(v).toFloat()
            vertex(rr * cos(u).toFloat(), rr * sin(u).toFloat(), .06f * sin(v).toFloat(), 0xffffff)
        }
        for (i in 0 until 40) for (j in 0 until 6) {
            ringPoint(i, j); ringPoint(i + 1, j); ringPoint(i, j + 1)
            ringPoint(i, j + 1); ringPoint(i + 1, j); ringPoint(i + 1, j + 1)
        }
        upload(11)

        // Natural clustered forest distribution with species and elevation zoning,
        // bucketed into 1 km zones for frustum culling and distance LOD.
        glGenBuffers(treeRootBuffers.size, treeRootBuffers, 0)
        val treeRnd = java.util.Random(37)
        val accepted = FloatArray(18000 * 5)
        var acceptedCount = 0
        fun forestCluster(x: Float, z: Float): Float {
            val a = sin((x * .0041 + sin((z * .0031).toDouble()) * 2.1).toFloat())
            val b = sin((z * .0057 + x * .0023 + 1.7).toDouble()).toFloat()
            val c = sin(((x + z) * .011 + .4).toDouble()).toFloat()
            return (.5f + .5f * (a + b + .6f * c) / 2.6f).coerceIn(0f, 1f)
        }
        var attempts = 0
        while (attempts < 150000 && acceptedCount < 18000) {
            attempts++
            val x = treeRnd.nextFloat() * 3400f - 1700f
            val z = treeRnd.nextFloat() * 12288f - 6144f
            val cluster = forestCluster(x, z)
            val roll = treeRnd.nextFloat()
            if (roll > .06f + .94f * cluster * cluster) continue
            val h = Valley.ground(x.toDouble(), z.toDouble()).toFloat()
            if (h < 2.4f || h > 455f) continue
            val gh = Valley.ground((x + 6).toDouble(), z.toDouble()).toFloat()
            val gz = Valley.ground(x.toDouble(), (z + 6).toDouble()).toFloat()
            val slope = sqrt((gh - h) * (gh - h) + (gz - h) * (gz - h)) / 6f
            if (slope > .88f) continue
            val elev = ((h - 2.4f) / 452f).coerceIn(0f, 1f)
            val density = (1.05f - elev * 1.15f).coerceIn(.08f, 1f)
            if (treeRnd.nextFloat() > density) continue
            val speciesRoll = treeRnd.nextFloat()
            val species = when {
                elev > .72f -> if (speciesRoll < .46f) 2 else if (speciesRoll < .72f) 0 else if (speciesRoll < .9f) 4 else 3
                elev > .42f -> if (speciesRoll < .30f) 2 else if (speciesRoll < .52f) 3 else if (speciesRoll < .78f) 0 else 1
                else -> if (speciesRoll < .34f) 1 else if (speciesRoll < .68f) 0 else if (speciesRoll < .86f) 2 else 3
            }
            val scaleBase = when (species) {
                0 -> 11f + treeRnd.nextFloat() * 12f
                1 -> 9f + treeRnd.nextFloat() * 10f
                2 -> 13f + treeRnd.nextFloat() * 11f
                3 -> 8f + treeRnd.nextFloat() * 9f
                else -> 9f + treeRnd.nextFloat() * 7f
            }
            val scale = (scaleBase * (.72f + treeRnd.nextFloat() * .62f - elev * .16f)).coerceAtLeast(5f)
            val p = acceptedCount * 5
            accepted[p] = x; accepted[p + 1] = h; accepted[p + 2] = z; accepted[p + 3] = scale; accepted[p + 4] = species.toFloat()
            acceptedCount++
        }
        val bucketCounts = Array(5) { IntArray(treeZones) }
        for (idx in 0 until acceptedCount) {
            val z = accepted[idx * 5 + 2]
            val species = accepted[idx * 5 + 4].toInt().coerceIn(0, 4)
            val zone = ((z + 6144f) / 1024f).toInt().coerceIn(0, treeZones - 1)
            bucketCounts[species][zone]++
        }
        for (s in 0 until 5) for (zone in 0 until treeZones) {
            val count = bucketCounts[s][zone]
            treeZoneCounts[s][zone] = count
            if (count == 0) continue
            val buf = ByteBuffer.allocateDirect(count * 4 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (idx in 0 until acceptedCount) {
                val sp = accepted[idx * 5 + 4].toInt().coerceIn(0, 4)
                if (sp != s) continue
                val z = accepted[idx * 5 + 2]
                val zz = ((z + 6144f) / 1024f).toInt().coerceIn(0, treeZones - 1)
                if (zz != zone) continue
                buf.put(accepted[idx * 5]).put(accepted[idx * 5 + 1]).put(z).put(accepted[idx * 5 + 3])
            }
            buf.flip()
            glBindBuffer(GL_ARRAY_BUFFER, treeRootBuffers[s * treeZones + zone])
            glBufferData(GL_ARRAY_BUFFER, buf.remaining() * 4, buf, GL_STATIC_DRAW)
        }

        fun fall(zSite: Float, side: Float) {
            val shore = shoreX(zSite, side)
            if (shore == 0f) return
            var waterX = shore
            for (i in 1..90) {
                val tx = shore - side * i * 2f
                if (Valley.ground(tx.toDouble(), zSite.toDouble()) <= 0.0) { waterX = tx; break }
            }
            fun point(t: Float, across: Float): FloatArray {
                val x = shore + side * 170f * (1f - t) + (waterX - shore) * t
                val z = zSite + (sin(t * 4.2) * 6.0).toFloat()
                return floatArrayOf(x, Valley.ground(x.toDouble(), z.toDouble()).coerceAtLeast(0.0).toFloat() + 1.2f, z + across * (4f + 6f * t))
            }
            fun emit(p: FloatArray, across: Float, t: Float) {
                val uv = ((across.coerceIn(0f, 1f) * 255).roundToInt() shl 16) or
                    ((t.coerceIn(0f, 1f) * 255).roundToInt() shl 8) or 128
                vertex(p[0], p[1], p[2], uv)
            }
            val rows = 24
            for (r in 0 until rows) {
                val t0 = r / rows.toFloat(); val t1 = (r + 1) / rows.toFloat()
                val a = point(t0, 0f); val b = point(t0, 1f); val c = point(t1, 0f); val d = point(t1, 1f)
                emit(a, 0f, t0); emit(b, 1f, t0); emit(c, 0f, t1)
                emit(c, 0f, t1); emit(b, 1f, t0); emit(d, 1f, t1)
            }
        }
        fall(-900f, -1f); fall(1450f, 1f); fall(-2600f, 1f); upload(9)

        // Lakeside alpine settlement.
        val buildRnd = java.util.Random(81)
        for (index in 0 until 18) {
            val z = -850f + index * 105f + buildRnd.nextFloat() * 35f
            val side = 1f
            val shore = shoreX(z, side)
            if (shore == 0f) continue
            val x = shore + side * (48f + buildRnd.nextFloat() * 62f)
            val g = Valley.ground(x.toDouble(), z.toDouble()).toFloat()
            if (g < 2f || g > 115f) continue
            val steep = abs(Valley.ground((x + 8).toDouble(), z.toDouble()).toFloat() - g) +
                abs(Valley.ground(x.toDouble(), (z + 8).toDouble()).toFloat() - g)
            if (steep > 11f) continue
            val hx = 4.2f + buildRnd.nextFloat() * 2.2f
            val hz = 3.8f + buildRnd.nextFloat() * 2.4f
            val wallHeight = 3.8f + buildRnd.nextFloat() * 3.2f
            box(x, g + 1f, z, hx + 1f, 3.2f, hz + 1f, 0x575b61)
            val base = g + 2.5f
            val wall = if (buildRnd.nextBoolean()) 0xd9d2c4 else 0x9a7b5e
            box(x, base + wallHeight * .5f, z, hx, wallHeight * .5f, hz, wall)
            roof(x, base + wallHeight, z, hx + 1.1f, hz + 1.1f, 2.2f + buildRnd.nextFloat() * 1.6f, if (buildRnd.nextBoolean()) 0x5a2d25 else 0x3d3a38)
            box(x + hx * .45f, base + wallHeight + 1.4f, z + hz * .3f, .35f, 1.4f, .35f, 0x6b6661)
            val win = 0xffcf74
            for (wy in 0..1) {
                val wyPos = base + 1.6f + wy * 2.2f
                if (wyPos < base + wallHeight - .7f) {
                    for (wx in listOf(-hx * .5f, hx * .5f)) {
                        box(x + wx, wyPos, z + hz + .03f, .48f, .58f, .03f, win)
                        box(x + wx, wyPos, z - hz - .03f, .48f, .58f, .03f, win)
                    }
                    for (wz in listOf(-hz * .5f, hz * .5f)) {
                        box(x + hx + .03f, wyPos, z + wz, .03f, .58f, .48f, win)
                        box(x - hx - .03f, wyPos, z + wz, .03f, .58f, .48f, win)
                    }
                }
            }
            box(x - hx * .35f, base + 1.15f, z + hz + .035f, .55f, 1.1f, .035f, 0x4a3024)
        }
        val churchZ = -160f
        val churchShore = shoreX(churchZ, 1f)
        if (churchShore != 0f) {
            val cx = churchShore + 95f
            val cg = Valley.ground(cx.toDouble(), churchZ.toDouble()).toFloat()
            if (cg > 2f) {
                val base = cg + 2f
                box(cx, cg + .5f, churchZ, 8f, 3.5f, 9.5f, 0x5b5f66)
                box(cx, base + 4.5f, churchZ, 6.8f, 4.5f, 8.2f, 0xe3ddd0)
                roof(cx, base + 9f, churchZ, 7.6f, 9f, 4f, 0x34363b)
                box(cx - 5.5f, base + 8f, churchZ, 2.5f, 8f, 2.5f, 0xe3ddd0)
                roof(cx - 5.5f, base + 16f, churchZ, 3f, 3f, 8f, 0x2c3035)
                box(cx - 5.5f, base + 24.3f, churchZ, .18f, 1.2f, .18f, 0xd8c28a)
                box(cx - 5.5f, base + 24.7f, churchZ, .7f, .16f, .16f, 0xd8c28a)
            }
        }
        upload(15)

        // Shore boulders.
        fun rockMesh(cx: Float, cy: Float, cz: Float, rx: Float, ry: Float, rz: Float, c: Int) {
            fun p(i: Int, j: Int): FloatArray {
                val a = i * PI / 6; val b = j * 2 * PI / 10
                val bump = (.78 + .2 * sin(i * 2.3 + j * 1.7) + .12 * sin(j * 3.1 + i)).toFloat()
                return floatArrayOf(
                    cx + rx * sin(a).toFloat() * cos(b).toFloat() * bump,
                    cy + ry * sin(a).toFloat() * sin(b).toFloat() * bump,
                    cz + rz * cos(a).toFloat() * bump
                )
            }
            for (i in 0 until 6) for (j in 0 until 10) {
                val A = p(i, j); val B = p(i + 1, j); val C = p(i, j + 1); val D = p(i + 1, j + 1)
                tri(A[0], A[1], A[2], B[0], B[1], B[2], C[0], C[1], C[2], c)
                tri(B[0], B[1], B[2], D[0], D[1], D[2], C[0], C[1], C[2], c)
            }
        }
        // Shore boulders (angular shoreline rock).
        val rockRnd = java.util.Random(53)
        for (k in 0 until 46) {
            val z = -5200f + rockRnd.nextFloat() * 10400f
            val side = if (rockRnd.nextBoolean()) 1f else -1f
            val shore = shoreX(z, side)
            if (shore == 0f) continue
            val x = shore + side * ((rockRnd.nextFloat() * 2f - 1f) * 34f)
            val g = Valley.ground(x.toDouble(), z.toDouble()).toFloat()
            val rad = 3f + rockRnd.nextFloat() * 7f
            rockMesh(x, max(0f, g) + rockRnd.nextFloat() * 4f - 1f, z, rad,
                rad * (.6f + rockRnd.nextFloat() * .6f), rad * (.8f + rockRnd.nextFloat() * .4f),
                if (rockRnd.nextBoolean()) 0x65635f else 0x78746c)
        }
        upload(16)
        last = 0L
    }

    private fun ensureSceneTarget(w: Int, h: Int) {
        if (w == targetW && h == targetH && sceneReady) return
        targetW = w; targetH = h
        aoW = max(1, w / 2); aoH = max(1, h / 2)
        bloomW = max(1, w / 4); bloomH = max(1, h / 4)
        reflW = max(1, w / 2); reflH = max(1, h / 2)
        reflValid = false
        if (sceneFbo[0] == 0) {
            glGenFramebuffers(1, sceneFbo, 0); glGenTextures(1, sceneTex, 0); glGenTextures(1, sceneDepth, 0)
        }
        glBindTexture(GL_TEXTURE_2D, sceneTex[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glBindTexture(GL_TEXTURE_2D, sceneDepth[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, w, h, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, null)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glBindFramebuffer(GL_FRAMEBUFFER, sceneFbo[0])
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, sceneTex[0], 0)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, sceneDepth[0], 0)
        glDrawBuffers(1, intArrayOf(GL_COLOR_ATTACHMENT0), 0)
        sceneReady = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE

        if (aoFbo[0] == 0) {
            glGenFramebuffers(1, aoFbo, 0); glGenTextures(1, aoTex, 0)
            glGenFramebuffers(1, bloomFboA, 0); glGenTextures(1, bloomTexA, 0)
            glGenFramebuffers(1, bloomFboB, 0); glGenTextures(1, bloomTexB, 0)
        }
        fun colorTarget(fbo: IntArray, tex: IntArray, tw: Int, th: Int): Boolean {
            glBindTexture(GL_TEXTURE_2D, tex[0])
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, tw, th, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glBindFramebuffer(GL_FRAMEBUFFER, fbo[0])
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex[0], 0)
            glDrawBuffers(1, intArrayOf(GL_COLOR_ATTACHMENT0), 0)
            return glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE
        }
        val okA = colorTarget(aoFbo, aoTex, aoW, aoH)
        val okB = colorTarget(bloomFboA, bloomTexA, bloomW, bloomH)
        val okC = colorTarget(bloomFboB, bloomTexB, bloomW, bloomH)

        if (reflFbo[0] == 0) {
            glGenFramebuffers(1, reflFbo, 0); glGenTextures(1, reflTex, 0); glGenRenderbuffers(1, reflDepth, 0)
        }
        glBindTexture(GL_TEXTURE_2D, reflTex[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, reflW, reflH, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glBindRenderbuffer(GL_RENDERBUFFER, reflDepth[0])
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, reflW, reflH)
        glBindFramebuffer(GL_FRAMEBUFFER, reflFbo[0])
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, reflTex[0], 0)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, reflDepth[0])
        glDrawBuffers(1, intArrayOf(GL_COLOR_ATTACHMENT0), 0)
        reflReady = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        postReady = sceneReady && okA && okB && okC
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceW = width; surfaceH = height
        glViewport(0, 0, width, height)
        Matrix.perspectiveM(projection, 0, 47f, width.toFloat() / height.coerceAtLeast(1), .5f, 5900f)
        glUseProgram(program); glUniform1i(shadowMap, 0); glUniform1i(detailMap, 1)
        glUniform1i(paintMap, 2); glUniform1i(reflectionMap, 3); glUniform1f(texel, 1f / shadowSize)
    }

    private fun terrainMicro(x: Float, z: Float): Float {
        return Valley.fineRelief(x.toDouble(), z.toDouble()) * 1.1f +
            sin(x * .19f + z * .07f) * .10f + cos(z * .23f - x * .03f) * .08f
    }

    private fun extractFrustum(m: FloatArray, p: Array<FloatArray>) {
        val r0x = m[0]; val r0y = m[4]; val r0z = m[8]; val r0w = m[12]
        val r1x = m[1]; val r1y = m[5]; val r1z = m[9]; val r1w = m[13]
        val r2x = m[2]; val r2y = m[6]; val r2z = m[10]; val r2w = m[14]
        val r3x = m[3]; val r3y = m[7]; val r3z = m[11]; val r3w = m[15]
        fun set(idx: Int, x: Float, y: Float, z: Float, w: Float) {
            val l = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
            p[idx][0] = x / l; p[idx][1] = y / l; p[idx][2] = z / l; p[idx][3] = w / l
        }
        set(0, r3x + r0x, r3y + r0y, r3z + r0z, r3w + r0w)
        set(1, r3x - r0x, r3y - r0y, r3z - r0z, r3w - r0w)
        set(2, r3x + r1x, r3y + r1y, r3z + r1z, r3w + r1w)
        set(3, r3x - r1x, r3y - r1y, r3z - r1z, r3w - r1w)
        set(4, r3x + r2x, r3y + r2y, r3z + r2z, r3w + r2w)
        set(5, r3x - r2x, r3y - r2y, r3z - r2z, r3w - r2w)
    }

    private fun boxInFrustum(p: Array<FloatArray>, cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float): Boolean {
        for (k in 0..5) {
            val pl = p[k]
            val d = pl[0] * cx + pl[1] * cy + pl[2] * cz + pl[3]
            val r = abs(pl[0]) * hx + abs(pl[1]) * hy + abs(pl[2]) * hz
            if (d + r < 0f) return false
        }
        return true
    }

    private fun tileVisible(tx: Float, tz: Float, fr: Array<FloatArray>): Boolean =
        boxInFrustum(fr, tx, 850f, tz, 6800f, 1300f, 6800f)

    private fun zoneBoxVisible(fr: Array<FloatArray>, tx: Float, tz: Float, zone: Int): Boolean {
        val zc = tz - 6144f + (zone + .5f) * 1024f
        return boxInFrustum(fr, tx, 260f, zc, 1750f, 320f, 540f)
    }

    private fun zoneDistanceXZ(tx: Float, zone: Int): Float {
        val zc = -6144f + (zone + .5f) * 1024f
        val dx = max(0f, abs(cullX - tx) - 1700f)
        val dz = max(0f, abs(cullZ - zc) - 512f)
        return sqrt(dx * dx + dz * dz)
    }

    private fun drawTreeTile(tx: Float, tz: Float, density: Float, fr: Array<FloatArray>) {
        if (density <= .002f) return
        glDisableVertexAttribArray(3)
        val maxDist = 1250f + 1650f * quality
        for (s in 0 until 5) {
            val geom = treeBuffers[s]
            if (counts[geom] <= 0) continue
            var bound = false
            for (zone in 0 until treeZones) {
                val cnt = treeZoneCounts[s][zone]
                if (cnt <= 0) continue
                if (!zoneBoxVisible(fr, tx, tz, zone)) continue
                if (zoneDistanceXZ(tx, zone) > maxDist) continue
                if (!bound) {
                    glBindBuffer(GL_ARRAY_BUFFER, buffers[geom])
                    glUniformMatrix4fv(transform, 1, false, model, 0)
                    glUniform1i(kind, 5)
                    for (k in 0..1) { glEnableVertexAttribArray(k); glVertexAttribPointer(k, 3, GL_FLOAT, false, 24, k * 12) }
                    bound = true
                }
                val instances = (cnt * density).toInt()
                if (instances <= 0) continue
                glBindBuffer(GL_ARRAY_BUFFER, treeRootBuffers[s * treeZones + zone])
                glEnableVertexAttribArray(2)
                glVertexAttribPointer(2, 4, GL_FLOAT, false, 16, 0); glVertexAttribDivisor(2, 1)
                glDrawArraysInstanced(GL_TRIANGLES, 0, counts[geom], instances)
                glDisableVertexAttribArray(2)
            }
        }
    }

    private fun shadowDrawTreeTile(tx: Float, tz: Float, density: Float, fr: Array<FloatArray>) {
        if (density <= .002f) return
        for (s in 0 until 5) {
            val geom = treeBuffers[s]
            if (counts[geom] <= 0) continue
            var bound = false
            for (zone in 0 until treeZones) {
                val cnt = treeZoneCounts[s][zone]
                if (cnt <= 0) continue
                if (!zoneBoxVisible(fr, tx, tz, zone)) continue
                if (!bound) {
                    glBindBuffer(GL_ARRAY_BUFFER, buffers[geom])
                    glUniformMatrix4fv(sModel, 1, false, model, 0)
                    glUniform1i(sKind, 5)
                    for (k in 0..1) { glEnableVertexAttribArray(k); glVertexAttribPointer(k, 3, GL_FLOAT, false, 24, k * 12) }
                    bound = true
                }
                val instances = (cnt * density).toInt()
                if (instances <= 0) continue
                glBindBuffer(GL_ARRAY_BUFFER, treeRootBuffers[s * treeZones + zone])
                glEnableVertexAttribArray(2)
                glVertexAttribPointer(2, 4, GL_FLOAT, false, 16, 0); glVertexAttribDivisor(2, 1)
                glDrawArraysInstanced(GL_TRIANGLES, 0, counts[geom], instances)
                glDisableVertexAttribArray(2)
            }
        }
    }

    private fun patchHeightAt(cx: Float, cz: Float, i: Int, j: Int): Float {
        val n = patchN; val half = n / 2
        val x = cx + (i - half) * patchStep
        val z = cz + (j - half) * patchStep
        val base = Valley.ground(x.toDouble(), z.toDouble()).toFloat()
        val edge = (min(min(i, n - i), min(j, n - j)) / 7f).coerceIn(0f, 1f)
        val fade = edge * edge * (3f - 2f * edge)
        return base + .18f + terrainMicro(x, z) * fade
    }

    private fun uploadPatchMesh(cx: Float, cz: Float) {
        val n = patchN; val size = n + 1; val half = n / 2
        patchData.clear()
        fun put(idx: Int) {
            val ii = idx % size; val jj = idx / size
            val h = patchHeights[idx]
            val hl = patchHeights[jj * size + max(0, ii - 1)]
            val hr = patchHeights[jj * size + min(size - 1, ii + 1)]
            val hd = patchHeights[max(0, jj - 1) * size + ii]
            val hu = patchHeights[min(size - 1, jj + 1) * size + ii]
            val avg = (hl + hr + hd + hu) * .25f
            val ao = (1f - ((avg - h) / 14f).coerceIn(0f, .62f)).coerceIn(.28f, 1f)
            val cav = (((h - avg) / 10f).coerceIn(-1f, 1f) * .5f + .5f).coerceIn(0f, 1f)
            val wx = cx + (ii - half) * patchStep; val wz = cz + (jj - half) * patchStep
            val macro = (.5f + .22f * sin((wx * .0017 + sin((wz * .0013).toDouble()) * 2.0).toFloat()) +
                .22f * sin((wz * .0021 + wx * .0009).toDouble()).toFloat()).coerceIn(0f, 1f)
            patchData.put(wx).put(h).put(wz).put(ao).put(cav).put(macro)
        }
        for (j in 0 until n) for (i in 0 until n) {
            val a = j * size + i; val b = a + 1; val c = a + size; val d = c + 1
            put(a); put(c); put(b); put(b); put(c); put(d)
        }
        patchNormals.clear()
        val invStep = 1f / (2f * patchStep)
        for (j in 0..n) for (i in 0..n) {
            val hl = patchHeights[j * size + max(0, i - 1)]
            val hr = patchHeights[j * size + min(n, i + 1)]
            val hd = patchHeights[max(0, j - 1) * size + i]
            val hu = patchHeights[min(n, j + 1) * size + i]
            val dx = (hr - hl) * invStep; val dz = (hu - hd) * invStep
            val il = 1f / sqrt(dx * dx + 1f + dz * dz)
            patchNormals.put(-dx * il).put(il).put(-dz * il)
        }
        patchNormals.flip()
        glBindBuffer(GL_ARRAY_BUFFER, patchNormalBuffer[0])
        glBufferData(GL_ARRAY_BUFFER, patchNormals.remaining() * 4, patchNormals, GL_DYNAMIC_DRAW)
        patchNormals.clear()
        patchData.flip()
        glBindBuffer(GL_ARRAY_BUFFER, buffers[21])
        glBufferData(GL_ARRAY_BUFFER, patchData.remaining() * 4, patchData, GL_DYNAMIC_DRAW)
        counts[21] = patchData.limit() / 6
        patchData.clear()
    }

    private fun updateTerrainPatch(px: Float, pz: Float) {
        val n = patchN
        val size = n + 1
        if (counts[21] == 0) {
            val cx = round(px / patchStep) * patchStep
            val cz = round(pz / patchStep) * patchStep
            for (j in 0..n) for (i in 0..n) patchHeights[j * size + i] = patchHeightAt(cx, cz, i, j)
            uploadPatchMesh(cx, cz)
            patchCenterX = cx; patchCenterZ = cz
            patching = false
            return
        }
        if (!patching && (abs(px - patchCenterX) >= 160f || abs(pz - patchCenterZ) >= 160f)) {
            pendingCenterX = round(px / patchStep) * patchStep
            pendingCenterZ = round(pz / patchStep) * patchStep
            patchRow = 0
            patching = true
        }
        if (!patching) return
        val end = min(n + 1, patchRow + 14)
        for (j in patchRow until end) for (i in 0..n) patchHeights[j * size + i] = patchHeightAt(pendingCenterX, pendingCenterZ, i, j)
        patchRow = end
        if (patchRow > n) {
            uploadPatchMesh(pendingCenterX, pendingCenterZ)
            patchCenterX = pendingCenterX; patchCenterZ = pendingCenterZ
            patching = false
        }
    }

    private fun draw(i: Int) {
        glBindBuffer(GL_ARRAY_BUFFER, buffers[i])
        glUniformMatrix4fv(transform, 1, false, model, 0)
        glUniform1i(kind, when (i) {
            5, 19, 23, 24, 25 -> 5
            21 -> 0
            26 -> 23
            else -> i
        })
        for (k in 0..1) { glEnableVertexAttribArray(k); glVertexAttribPointer(k, 3, GL_FLOAT, false, 24, k * 12) }
        if (i == 0 || i == 21) {
            glBindBuffer(GL_ARRAY_BUFFER, if (i == 0) buffers[27] else patchNormalBuffer[0])
            glEnableVertexAttribArray(3)
            glVertexAttribPointer(3, 3, GL_FLOAT, false, 12, 0)
        } else glDisableVertexAttribArray(3)
        glDrawArrays(GL_TRIANGLES, 0, counts[i])
    }

    private fun vapor(f: Flight) {
        if (plane[15] != 0f && time - emitted > .034f && f.state.isEmpty()) {
            val a = wake[head]; head = (head + 1) % wake.size; emitted = time
            for (k in 0..2) {
                a[k] = plane[12 + k] - 5.85f * plane[k]
                a[k + 3] = plane[12 + k] + 5.85f * plane[k]
            }
            a[6] = time
            wakeCount = min(wakeCount + 1, wake.size)
        }
        val strength = ((f.speed - 39) / 30).coerceIn(0.0, 1.0) *
            (1 - f.y / 1700).coerceIn(0.0, 1.0) * (.56 + abs(f.bank) * .4)
        trail.clear()
        for (s in 0 until wakeCount - 1) {
            val a = wake[(head - wakeCount + s + wake.size * 2) % wake.size]
            val b = wake[(head - wakeCount + s + 1 + wake.size * 2) % wake.size]
            if (a[6] <= 0 || b[6] <= 0 || time - a[6] > 2.6f) continue
            for (k in 0..3 step 3) {
                fun p(v: FloatArray, side: Float) {
                    val age = time - v[6]; val w = side * (.06f + age * .52f)
                    trail.put(v[k] + w * view[0]).put(v[k + 1] + w * view[4] - age * .38f).put(v[k + 2] + w * view[8])
                        .put((strength * (1 - age / 2.6)).toFloat()).put(if (side < 0) 0f else 1f).put(0f)
                }
                p(a, -1f); p(b, -1f); p(a, 1f); p(a, 1f); p(b, -1f); p(b, 1f)
            }
        }
        counts[7] = trail.position() / 6; trail.flip(); glBindBuffer(GL_ARRAY_BUFFER, buffers[7])
        glBufferData(GL_ARRAY_BUFFER, trail.remaining() * 4, trail, GL_STREAM_DRAW)
        Matrix.setIdentityM(model, 0); glEnable(GL_BLEND)
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glDepthMask(false); draw(7); glDepthMask(true); glDisable(GL_BLEND)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime(); val f = flight; val previous = last; last = now
        val dt = if (previous == 0L || f.state.isNotEmpty()) 0.0 else ((now - previous) * 1e-9).coerceIn(0.0, .1)
        if (dt > 0) {
            average += (dt - average) * .12
            if (++sample >= 30) {
                sample = 0
                fps = (1.0 / average).toFloat()
                if (qualityOverride > 0f) {
                    quality = qualityOverride.coerceIn(.25f, 1f)
                } else {
                    val step = when {
                        thermal >= 3 -> -.22f
                        thermal >= 2 -> -.12f
                        average > .021 -> -.12f
                        average > .0185 -> -.06f
                        average < .017 -> .04f
                        else -> 0f
                    }
                    quality = (quality + step).coerceIn(.25f, 1f)
                }
            }
            Weather.blend(weatherNow, weatherTarget, (1 - exp(-dt * 2.0)).toFloat())
        }
        f.advance(dt)
        if (dt > 0) {
            if (f.state.isNotEmpty() && f.state != "Paused") {
                record(f.state)
            } else if (f.state.isEmpty()) {
                sessionSeconds += dt.toFloat()
                sessionDistance += (f.speed * cos(f.path) * dt).toFloat()
                sessionMaxAlt = max(sessionMaxAlt, f.y.toFloat())
                sessionTopSpeed = max(sessionTopSpeed, f.speed.toFloat())
                val hit = tour.update(f, dt.toFloat())
                sessionRings = max(sessionRings, tour.current)
                if (hit) ringFlash = 1f
                if (tour.complete && f.state.isEmpty()) {
                    tourBanner = true
                    f.pause()
                    record("Paused")
                }
            }
            ringFlash *= exp(-dt * 3.5).toFloat()
        }
        time += dt.toFloat()
        spin = (spin + dt.toFloat() * (3900 + 11100 * f.power.toFloat())) % 360f
        yaw += (f.heading - yaw) * (1 - exp(-7 * dt)); tilt += (f.path - tilt) * (1 - exp(-5 * dt))
        val x = f.x.toFloat(); val y = f.y.toFloat(); val z = f.z.toFloat()
        Matrix.setIdentityM(plane, 0); Matrix.translateM(plane, 0, x, y, z)
        Matrix.rotateM(plane, 0, Math.toDegrees(-f.heading).toFloat(), 0f, 1f, 0f)
        Matrix.rotateM(plane, 0, Math.toDegrees(f.path).toFloat(), 1f, 0f, 0f)
        Matrix.rotateM(plane, 0, Math.toDegrees(-f.bank).toFloat(), 0f, 0f, 1f)

        val shake = .022f * sin(time * 64) * abs(f.power - .6).toFloat()
        val chaseX = x - 12.6f * sin(yaw).toFloat()
        val chaseZ = z + 12.6f * cos(yaw).toFloat()
        val chaseY = max(y + 3.4f - 11.5f * sin(tilt).toFloat() + shake,
            max(0.0, Valley.ground(chaseX.toDouble(), chaseZ.toDouble())).toFloat() + 2f)
        val chaseTargetX = x; val chaseTargetY = y + 1.2f; val chaseTargetZ = z
        Matrix.multiplyMV(cockpitEye, 0, plane, 0, localEye, 0)
        Matrix.multiplyMV(cockpitTarget, 0, plane, 0, localTarget, 0)
        Matrix.multiplyMV(cockpitUp, 0, plane, 0, localUp, 0)
        val ul = sqrt(cockpitUp[0] * cockpitUp[0] + cockpitUp[1] * cockpitUp[1] + cockpitUp[2] * cockpitUp[2]).coerceAtLeast(.0001f)
        cockpitUp[0] /= ul; cockpitUp[1] /= ul; cockpitUp[2] /= ul
        cameraBlend += ((if (cockpit) 1f else 0f) - cameraBlend) * (1 - exp(-8 * dt)).toFloat()
        val bl = cameraBlend.coerceIn(0f, 1f)
        camEye[0] = chaseX * (1 - bl) + cockpitEye[0] * bl
        camEye[1] = chaseY * (1 - bl) + cockpitEye[1] * bl
        camEye[2] = chaseZ * (1 - bl) + cockpitEye[2] * bl
        camTarget[0] = chaseTargetX * (1 - bl) + cockpitTarget[0] * bl
        camTarget[1] = chaseTargetY * (1 - bl) + cockpitTarget[1] * bl
        camTarget[2] = chaseTargetZ * (1 - bl) + cockpitTarget[2] * bl
        val bankRoll = (-f.bank * .16).toFloat()
        val cfx = sin(yaw).toFloat(); val cfz = -cos(yaw).toFloat()
        val chaseUpX = -cfz * sin(bankRoll)
        val chaseUpY = cos(bankRoll)
        val chaseUpZ = cfx * sin(bankRoll)
        camUp[0] = chaseUpX * (1 - bl) + cockpitUp[0] * bl
        camUp[1] = chaseUpY * (1 - bl) + cockpitUp[1] * bl
        camUp[2] = chaseUpZ * (1 - bl) + cockpitUp[2] * bl
        val upl = sqrt(camUp[0] * camUp[0] + camUp[1] * camUp[1] + camUp[2] * camUp[2]).coerceAtLeast(.0001f)
        camUp[0] /= upl; camUp[1] /= upl; camUp[2] /= upl
        Matrix.setLookAtM(view, 0, camEye[0], camEye[1], camEye[2], camTarget[0], camTarget[1], camTarget[2], camUp[0], camUp[1], camUp[2])
        val aspect = surfaceW.toFloat() / surfaceH.coerceAtLeast(1)
        val speedFov = ((f.speed - 55.0) / 65.0).coerceIn(0.0, 1.0).toFloat() * 7f
        val speedBlur = ((f.speed - 70.0) / 60.0).coerceIn(0.0, 1.0).toFloat()
        val fov = 49f + bl * 12f + speedFov
        Matrix.perspectiveM(projection, 0, fov, aspect, .5f, 5900f)
        Matrix.multiplyMM(vp, 0, projection, 0, view, 0)
        Matrix.invertM(invProj, 0, projection, 0)
        Matrix.multiplyMM(vpReflect, 0, vp, 0, mirror, 0)
        val ex = camEye[0]; val ey = camEye[1]; val ez = camEye[2]

        val sunX = weatherNow[Weather.SUN]; val sunY = weatherNow[Weather.SUN + 1]; val sunZ = weatherNow[Weather.SUN + 2]
        val fx = sin(yaw).toFloat(); val fz = -cos(yaw).toFloat()
        val lx = ex + fx * 180f; val ly = max(0f, y - 60f); val lz = ez + fz * 180f
        Matrix.setLookAtM(lightView, 0, lx + sunX * 2800f, ly + sunY * 2800f, lz + sunZ * 2800f, lx, ly, lz, 0f, 1f, 0f)
        Matrix.orthoM(lightProj, 0, -1050f, 1050f, -1050f, 1050f, 1f, 6000f)
        Matrix.multiplyMM(lightVP, 0, lightProj, 0, lightView, 0)
        extractFrustum(vp, frustum)
        extractFrustum(lightVP, shadowFrustum)
        cullX = ex; cullZ = ez
        val renderScale = ((.55f + .45f * quality) * 20f).roundToInt() / 20f
        ensureSceneTarget(surfaceW, surfaceH)
        sceneW = max(1, (targetW * renderScale).toInt()).coerceAtMost(targetW)
        sceneH = max(1, (targetH * renderScale).toInt()).coerceAtMost(targetH)
        reflVpW = max(1, sceneW / 3); reflVpH = max(1, sceneH / 3)
        updateTerrainPatch(camEye[0], camEye[2])
        val i0 = floor((ex - 6000) / 12288 + .5).toInt(); val i1 = floor((ex + 6000) / 12288 + .5).toInt()
        val j0 = floor((ez - 6000) / 12288 + .5).toInt(); val j1 = floor((ez + 6000) / 12288 + .5).toInt()
        var visTileCount = 0
        for (i in i0..i1) for (j in j0..j1) {
            if (tileVisible(i * 12288f, j * 12288f, frustum)) {
                visTileI[visTileCount] = i; visTileJ[visTileCount] = j; visTileCount++
            }
        }

        if (shadowReady) {
            glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo[0]); glViewport(0, 0, shadowSize, shadowSize); glClear(GL_DEPTH_BUFFER_BIT)
            glUseProgram(shadowProgram); glUniformMatrix4fv(sLightVP, 1, false, lightVP, 0)
            glActiveTexture(GL_TEXTURE4); glBindTexture(GL_TEXTURE_2D, leafTex[0]); glUniform1i(sLeafMap, 4); glActiveTexture(GL_TEXTURE0)
            glDisableVertexAttribArray(3)
            fun shadowDraw(i: Int) {
                glBindBuffer(GL_ARRAY_BUFFER, buffers[i]); glUniformMatrix4fv(sModel, 1, false, model, 0)
                glUniform1i(sKind, if (i == 21) 0 else i)
                for (k in 0..1) { glEnableVertexAttribArray(k); glVertexAttribPointer(k, 3, GL_FLOAT, false, 24, k * 12) }
                glDrawArrays(GL_TRIANGLES, 0, counts[i])
            }
            Matrix.setIdentityM(model, 0); shadowDraw(21)
            for (i in i0..i1) for (j in j0..j1) {
                if (abs(lx - i * 12288f) < 2000 && abs(lz - j * 12288f) < 2000 &&
                    quality > .35f && abs(ex - i * 12288f) < 4300 && abs(ez - j * 12288f) < 9000) {
                    Matrix.setIdentityM(model, 0); Matrix.translateM(model, 0, i * 12288f, 0f, j * 12288f)
                    shadowDrawTreeTile(i * 12288f, j * 12288f, quality * .18f, shadowFrustum)
                }
            }
            plane.copyInto(model); shadowDraw(1)
        }

        fun bindMain(vpMat: FloatArray, rw: Int, rh: Int, planar: Float) {
            val w = weatherNow
            glUniform3f(uSun, w[0], w[1], w[2]); glUniform3f(uLightColor, w[3], w[4], w[5]); glUniform3f(uGlowColor, w[6], w[7], w[8])
            glUniform1f(uSunPower, w[9]); glUniform3f(uSkyLow, w[10], w[11], w[12]); glUniform3f(uSkyHigh, w[13], w[14], w[15])
            glUniform1f(uAmbient, w[16]); glUniform1f(uFog, w[17]); glUniform1f(uCloud, w[18]); glUniform1f(uWaves, w[19])
            glUniform3f(uWater, w[20], w[21], w[22]); glUniform3f(uFogTint, w[23], w[24], w[25])
            glUniform2f(uResolution, rw.toFloat(), rh.toFloat())
            glUniform2f(reflUniform, reflScaleX, reflScaleY)
            glUniform1f(uPlanar, planar)
            glUniformMatrix4fv(camera, 1, false, vpMat, 0); glUniform3f(eye, ex, ey, ez)
            glUniform1f(clock, time); glUniform1f(detail, quality)
            glUniform3f(velocity, (sin(f.heading) * f.speed).toFloat(), (sin(f.path) * f.speed).toFloat(), (-cos(f.heading) * f.speed).toFloat())
            glUniform3f(uPlayer, x, y, z)
        }
        fun prepareMainProgram() {
            glUseProgram(program)
            glActiveTexture(GL_TEXTURE4); glBindTexture(GL_TEXTURE_2D, leafTex[0]); glUniform1i(leafMap, 4)
            glActiveTexture(GL_TEXTURE5); glBindTexture(GL_TEXTURE_2D, lakeTex[0]); glUniform1i(lakeMap, 5)
            glActiveTexture(GL_TEXTURE6); glBindTexture(GL_TEXTURE_2D, rockTex[0]); glUniform1i(rockMap, 6)
            glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, shadowTex[0])
            glUniform1i(shadowMap, 0); glUniform1i(detailMap, 1); glUniform1i(paintMap, 2)
            glUniform1i(shadows, if (shadowReady) 1 else 0)
            glUniform1f(texel, 1f / shadowSize); glUniformMatrix4fv(uLightVP, 1, false, lightVP, 0)
        }

        val doRefl = reflReady && quality > .35f
        if (!doRefl) reflValid = false
        val renderRefl = doRefl && (!reflValid || (frameCount and 1L) == 0L)
        if (renderRefl) {
            reflScaleX = reflVpW.toFloat() / reflW.coerceAtLeast(1)
            reflScaleY = reflVpH.toFloat() / reflH.coerceAtLeast(1)
            glBindFramebuffer(GL_FRAMEBUFFER, reflFbo[0]); glViewport(0, 0, reflVpW, reflVpH)
            glDepthMask(true); glDisable(GL_BLEND)
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            prepareMainProgram()
            bindMain(vpReflect, reflVpW, reflVpH, -1f)
            Matrix.setIdentityM(model, 0); Matrix.translateM(model, 0, ex, ey, ez); glDepthMask(false); draw(6); glDepthMask(true)
            for (t in 0 until visTileCount) {
                val ti = visTileI[t] * 12288f; val tj = visTileJ[t] * 12288f
                Matrix.setIdentityM(model, 0); Matrix.translateM(model, 0, ti, 0f, tj); draw(0)
            }
            Matrix.setIdentityM(model, 0); draw(21)
            for (t in 0 until visTileCount) {
                val ti = visTileI[t] * 12288f; val tj = visTileJ[t] * 12288f
                Matrix.setIdentityM(model, 0); Matrix.translateM(model, 0, ti, 0f, tj)
                draw(16); draw(15)
                if (quality > .55f) drawTreeTile(ti, tj, quality * .24f, frustum)
            }
            reflValid = true
        }

        glBindFramebuffer(GL_FRAMEBUFFER, sceneFbo[0]); glViewport(0, 0, sceneW, sceneH)
        glDepthMask(true); glDisable(GL_BLEND)
        prepareMainProgram()
        glActiveTexture(GL_TEXTURE3); glBindTexture(GL_TEXTURE_2D, reflTex[0]); glUniform1i(reflectionMap, 3); glActiveTexture(GL_TEXTURE0)
        bindMain(vp, sceneW, sceneH, if (doRefl && reflValid) 1f else 0f)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)

        Matrix.setIdentityM(model, 0); Matrix.translateM(model, 0, ex, ey, ez); glDepthMask(false); draw(6); glDepthMask(true)
        for (t in 0 until visTileCount) {
            val ti = visTileI[t] * 12288f; val tj = visTileJ[t] * 12288f
            Matrix.setIdentityM(model, 0); Matrix.translateM(model, 0, ti, 0f, tj); draw(0)
        }
        Matrix.setIdentityM(model, 0); draw(21)
        glEnable(GL_BLEND); glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA); glDepthMask(false)
        for (t in 0 until visTileCount) {
            val ti = visTileI[t] * 12288f; val tj = visTileJ[t] * 12288f
            Matrix.setIdentityM(model, 0); Matrix.translateM(model, 0, ti, 0f, tj); draw(10)
        }
        glDepthMask(true); glDisable(GL_BLEND)
        for (t in 0 until visTileCount) {
            val ti = visTileI[t] * 12288f; val tj = visTileJ[t] * 12288f
            Matrix.setIdentityM(model, 0); Matrix.translateM(model, 0, ti, 0f, tj)
            if (abs(ex - ti) < 6500 && abs(ez - tj) < 6500) {
                draw(16)
                draw(15)
            }
            drawTreeTile(ti, tj, min(1f, quality), frustum)
        }
        glEnable(GL_BLEND); glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA); glDepthMask(false)
        for (t in 0 until visTileCount) {
            val ti = visTileI[t] * 12288f; val tj = visTileJ[t] * 12288f
            Matrix.setIdentityM(model, 0); Matrix.translateM(model, 0, ti, 0f, tj); draw(26)
        }
        glDepthMask(true); glDisable(GL_BLEND)
        if (!tour.complete) {
            val cp = tour.points[tour.current]
            val cpx = cp.x.toFloat(); val cpy = cp.y.toFloat(); val cpz = cp.z.toFloat()
            val ang = Math.toDegrees(atan2((ex - cpx).toDouble(), (ez - cpz).toDouble())).toFloat()
            Matrix.setIdentityM(model, 0); Matrix.translateM(model, 0, cpx, cpy, cpz)
            Matrix.rotateM(model, 0, ang, 0f, 1f, 0f)
            Matrix.scaleM(model, 0, cp.radius.toFloat(), cp.radius.toFloat(), cp.radius.toFloat())
            glUniform1f(uPulse, ringFlash)
            draw(11)
        }
        glEnable(GL_BLEND); glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA); glDepthMask(false)
        for (i in i0..i1) for (j in j0..j1) {
            if (abs(ex - i * 12288f) < 6500 && abs(ez - j * 12288f) < 6500) {
                Matrix.setIdentityM(model, 0); Matrix.translateM(model, 0, i * 12288f, 0f, j * 12288f); draw(9)
            }
        }
        glDepthMask(true); glDisable(GL_BLEND)

        plane.copyInto(model); draw(1)
        plane.copyInto(model); draw(22)
        plane.copyInto(model); draw(13)
        plane.copyInto(model)
        Matrix.translateM(model, 0, 0f, .64f, -1.02f)
        Matrix.rotateM(model, 0, (-22 * f.pitch).toFloat(), 1f, 0f, 0f)
        Matrix.rotateM(model, 0, (-35 * f.roll).toFloat(), 0f, 0f, 1f)
        draw(18)
        plane.copyInto(model); Matrix.translateM(model, 0, 0f, 0f, -3.68f); Matrix.rotateM(model, 0, spin, 0f, 0f, 1f); draw(2)
        if (f.power > .22) {
            plane.copyInto(model); Matrix.translateM(model, 0, 0f, 0f, -3.66f)
            glEnable(GL_BLEND); glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
            glDepthMask(false); draw(17); glDepthMask(true); glDisable(GL_BLEND)
        }
        plane.copyInto(model); Matrix.translateM(model, 0, 0f, 0f, .23f); Matrix.rotateM(model, 0, (-18 * f.roll).toFloat(), 1f, 0f, 0f); draw(3)
        plane.copyInto(model); Matrix.translateM(model, 0, 0f, 0f, 3.41f); Matrix.rotateM(model, 0, (-20 * f.pitch).toFloat(), 1f, 0f, 0f); draw(4)
        plane.copyInto(model); draw(14)
        plane.copyInto(model)
        glEnable(GL_BLEND); glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glDepthMask(false); draw(12); glDepthMask(true); glDisable(GL_BLEND)
        vapor(f)

        if (postReady) {
            val scaleX = sceneW.toFloat() / targetW.coerceAtLeast(1)
            val scaleY = sceneH.toFloat() / targetH.coerceAtLeast(1)
            val aoOn = quality > .4f
            glDisable(GL_DEPTH_TEST); glDisable(GL_BLEND); glDepthMask(false)
            glBindVertexArray(postVao[0])
            if (aoOn) {
                glBindFramebuffer(GL_FRAMEBUFFER, aoFbo[0]); glViewport(0, 0, aoW, aoH)
                glUseProgram(aoProgram)
                glActiveTexture(GL_TEXTURE3); glBindTexture(GL_TEXTURE_2D, sceneDepth[0])
                glUniform1i(aoMap, 3); glUniform2f(aoTexel, 1f / sceneW, 1f / sceneH)
                glUniform2f(aoScale, scaleX, scaleY)
                glUniformMatrix4fv(aoInvProj, 1, false, invProj, 0)
                glDrawArrays(GL_TRIANGLES, 0, 3)
            }

            glBindFramebuffer(GL_FRAMEBUFFER, bloomFboA[0]); glViewport(0, 0, bloomW, bloomH)
            glUseProgram(brightProgram)
            glActiveTexture(GL_TEXTURE3); glBindTexture(GL_TEXTURE_2D, sceneTex[0])
            glUniform1i(brightMap, 3); glUniform2f(brightTexel, 1f / targetW, 1f / targetH)
            glUniform2f(brightScale, scaleX, scaleY)
            glDrawArrays(GL_TRIANGLES, 0, 3)

            glBindFramebuffer(GL_FRAMEBUFFER, bloomFboB[0])
            glUseProgram(blurProgram)
            glActiveTexture(GL_TEXTURE3); glBindTexture(GL_TEXTURE_2D, bloomTexA[0])
            glUniform1i(blurMap, 3); glUniform2f(blurDir, 1f / bloomW, 0f)
            glDrawArrays(GL_TRIANGLES, 0, 3)

            glBindFramebuffer(GL_FRAMEBUFFER, bloomFboA[0])
            glActiveTexture(GL_TEXTURE3); glBindTexture(GL_TEXTURE_2D, bloomTexB[0])
            glUniform2f(blurDir, 0f, 1f / bloomH)
            glDrawArrays(GL_TRIANGLES, 0, 3)

            glBindFramebuffer(GL_FRAMEBUFFER, 0); glViewport(0, 0, surfaceW, surfaceH)
            glUseProgram(compositeProgram)
            glActiveTexture(GL_TEXTURE3); glBindTexture(GL_TEXTURE_2D, sceneTex[0]); glUniform1i(compScene, 3)
            glActiveTexture(GL_TEXTURE4); glBindTexture(GL_TEXTURE_2D, aoTex[0]); glUniform1i(compAo, 4)
            glActiveTexture(GL_TEXTURE5); glBindTexture(GL_TEXTURE_2D, bloomTexA[0]); glUniform1i(compBloom, 5)
            glUniform2f(compTexel, 1f / targetW, 1f / targetH)
            glUniform2f(compScale, scaleX, scaleY)
            glUniform1f(compAoOn, if (aoOn) 1f else 0f)
            glUniform1f(compDetail, quality)
            glUniform1f(compSpeed, speedBlur)
            var flowX = (sin(f.heading - yaw) * 2.2 + sin(f.bank) * .25).toFloat()
            var flowY = (sin(f.path - tilt) * 1.8 - f.bank * .22).toFloat()
            val flowLen = sqrt(flowX * flowX + flowY * flowY)
            if (flowLen > 1f) {
                flowX /= flowLen
                flowY /= flowLen
            }
            glUniform2f(compFlow, flowX, flowY)
            glDrawArrays(GL_TRIANGLES, 0, 3)
            glActiveTexture(GL_TEXTURE0); glBindVertexArray(vao[0])
            glEnable(GL_DEPTH_TEST); glDepthMask(true)
        } else {
            glBindFramebuffer(GL_READ_FRAMEBUFFER, sceneFbo[0]); glReadBuffer(GL_COLOR_ATTACHMENT0)
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0)
            glBlitFramebuffer(0, 0, sceneW, sceneH, 0, 0, surfaceW, surfaceH, GL_COLOR_BUFFER_BIT, GL_LINEAR)
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
        }
        val ringPoint = tour.points[tour.current.coerceAtMost(tour.points.size - 1)]
        info = Info(
            speed = (f.speed * 3.6).roundToInt(), alt = y.roundToInt().coerceAtLeast(0),
            power = f.power.toFloat(), state = f.state, z = f.z,
            ring = tour.current, rings = Tour.COUNT, tourTime = tour.elapsed,
            tourComplete = tour.complete, tourBanner = tourBanner,
            stalled = f.stalled, ringPulse = tour.pulseCount,
            x = f.x, y = f.y, heading = f.heading.toFloat(),
            ringX = ringPoint.x.toFloat(), ringY = ringPoint.y.toFloat(), ringZ = ringPoint.z.toFloat()
        )
        frameCount++
    }
}
