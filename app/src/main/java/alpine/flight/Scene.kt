package alpine.flight

import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

class Scene : GLSurfaceView.Renderer {
    data class Info(val speed: Int, val alt: Int, val power: Float, val state: String, val z: Double)

    @Volatile
    var info = Info(234, 180, .6f, "", 0.0)

    var flight = Flight()

    @Volatile
    var last = 0L

    fun restart() {
        flight = Flight()
        last = 0L
    }

    fun togglePause() {
        if (flight.state.isEmpty() || flight.state == "Paused") flight.pause()
        last = 0L
    }

    fun pauseIfFlying() {
        if (flight.state.isEmpty()) flight.pause()
        last = 0L
    }

    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val model = FloatArray(16)
    private var transform = 0
    private var camera = 0
    private val buffers = IntArray(2)
    private val counts = IntArray(2)
    private val vao = IntArray(1)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        val ok = IntArray(1)
        val program = glCreateProgram()

        fun attach(type: Int, source: String) {
            val shader = glCreateShader(type)
            glShaderSource(shader, source)
            glCompileShader(shader)
            glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { glGetShaderInfoLog(shader) }
            glAttachShader(program, shader)
            glDeleteShader(shader)
        }

        attach(GL_VERTEX_SHADER, """#version 300 es
        layout(location=0) in vec3 point;
        layout(location=1) in vec3 tint;
        uniform mat4 vp,model;
        out vec3 color,world;
        void main(){vec4 p=model*vec4(point,1.);world=p.xyz;color=tint;gl_Position=vp*p;}
        """)
        attach(GL_FRAGMENT_SHADER, """#version 300 es
        precision highp float;
        in vec3 color,world;
        out vec4 pixel;
        void main(){
          vec3 n=normalize(cross(dFdx(world),dFdy(world)));
          if(!gl_FrontFacing) n=-n;
          vec3 c=color;
          if(color.r<0.){
            c=mix(vec3(.13,.33,.24),vec3(.42,.45,.48),smoothstep(120.,650.,world.y));
            c=mix(c,vec3(.94,.96,1.),smoothstep(630.,970.,world.y+160.*n.y));
          }
          c*=.72+.37*dot(n,normalize(vec3(.7,.8,-.35)));
          pixel=vec4(mix(c,vec3(.57,.75,.91),smoothstep(180.,5600.,1./gl_FragCoord.w)),1.);
        }
        """)
        glLinkProgram(program)
        glGetProgramiv(program, GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { glGetProgramInfoLog(program) }
        glUseProgram(program)
        transform = glGetUniformLocation(program, "model")
        camera = glGetUniformLocation(program, "vp")
        glEnable(GL_DEPTH_TEST)
        glClearColor(.57f, .75f, .91f, 1f)
        glGenBuffers(2, buffers, 0)
        glGenVertexArrays(1, vao, 0)
        glBindVertexArray(vao[0])

        // Terrain, lake and sixteen possible aircraft parts share one direct buffer (24 bytes/vertex).
        val capacity = (Valley.size * Valley.size * 6 + 256 + 16 * 12 * 24 * 6) * 24
        val data = ByteBuffer.allocateDirect(capacity).order(ByteOrder.nativeOrder()).asFloatBuffer()

        fun vertex(x: Float, y: Float, z: Float, color: Int) {
            data.put(x).put(y).put(z)
                .put(if (color < 0) -1f else (color shr 16) / 255f)
                .put((color shr 8 and 255) / 255f)
                .put((color and 255) / 255f)
        }

        fun upload(i: Int) {
            counts[i] = data.position() / 6
            data.flip()
            glBindBuffer(GL_ARRAY_BUFFER, buffers[i])
            glBufferData(GL_ARRAY_BUFFER, data.remaining() * 4, data, GL_STATIC_DRAW)
            data.clear()
        }

        fun land(i: Int, j: Int) = vertex((i - 128) * 48f, Valley.node(i, j), (j - 128) * 48f, -1)
        for (i in 0..255) for (j in 0..255) {
            land(i, j); land(i, j + 1); land(i + 1, j)
            land(i + 1, j); land(i, j + 1); land(i + 1, j + 1)
        }
        fun lake(i: Int, j: Int) = vertex(i * 6144f, 0f, j * 6144f, 0x26779d)
        lake(-1, -1); lake(1, -1); lake(-1, 1); lake(-1, 1); lake(1, -1); lake(1, 1)
        upload(0)

        fun body(x: Float, y: Float, z: Float, w: Float, h: Float, length: Float, color: Int) {
            fun p(i: Int, j: Int) {
                val a = i * Math.PI / 12
                val b = j * Math.PI / 12
                vertex(
                    x + w * (sin(a) * cos(b)).toFloat(),
                    y + h * (sin(a) * sin(b)).toFloat(),
                    z + length * cos(a).toFloat(),
                    color
                )
            }
            for (i in 0..11) for (j in 0..23) {
                p(i, j); p(i + 1, j); p(i, j + 1)
                p(i, j + 1); p(i + 1, j); p(i + 1, j + 1)
            }
        }
        val red = 0xee1737
        val white = 0xf9faff
        body(0f, 0f, 0f, .63f, .67f, 3.6f, white)
        body(0f, .51f, -.7f, .51f, .49f, 1.28f, 0x244060)
        body(0f, -.16f, -.46f, 5.65f, .14f, 1f, white)
        for (side in listOf(-1f, 1f)) {
            body(side * 5f, -.16f, -.46f, .79f, .092f, .62f, red)
            body(side * .86f, -.16f, -.46f, .5f, .17f, 1.02f, red)
        }
        body(0f, .15f, 2.96f, 2.47f, .09f, .53f, red)
        body(0f, .57f, 2.94f, .09f, .94f, .59f, red)
        body(0f, 0f, -3.63f, .055f, .95f, .035f, 0x243344)
        body(0f, 0f, -3.62f, .24f, .24f, .34f, red)
        upload(1)
        last = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        glViewport(0, 0, width, height)
        Matrix.perspectiveM(projection, 0, 47f, width.toFloat() / height, .5f, 5900f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val f = flight
        if (last != 0L) f.advance((now - last) * 1e-9)
        last = now

        val x = f.x.toFloat()
        val y = f.y.toFloat()
        val z = f.z.toFloat()
        val ex = x - 17f * sin(f.heading).toFloat()
        val ez = z + 17f * cos(f.heading).toFloat()
        val ey = max(
            y + 4.7f - 15f * sin(f.path).toFloat(),
            max(0.0, Valley.ground(ex.toDouble(), ez.toDouble())).toFloat() + 2f
        )
        Matrix.setLookAtM(view, 0, ex, ey, ez, x, y + 1.55f, z, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, projection, 0, view, 0)

        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        glUniformMatrix4fv(camera, 1, false, vp, 0)

        fun draw(i: Int) {
            glBindBuffer(GL_ARRAY_BUFFER, buffers[i])
            glUniformMatrix4fv(transform, 1, false, model, 0)
            for (k in 0..1) {
                glEnableVertexAttribArray(k)
                glVertexAttribPointer(k, 3, GL_FLOAT, false, 24, 12 * k)
            }
            glDrawArrays(GL_TRIANGLES, 0, counts[i])
        }

        val minI = floor((ex - 6000) / 12288 + .5).toInt()
        val maxI = floor((ex + 6000) / 12288 + .5).toInt()
        val minJ = floor((ez - 6000) / 12288 + .5).toInt()
        val maxJ = floor((ez + 6000) / 12288 + .5).toInt()
        for (i in minI..maxI) for (j in minJ..maxJ) {
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, i * 12288f, 0f, j * 12288f)
            draw(0)
        }

        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, x, y, z)
        Matrix.rotateM(model, 0, Math.toDegrees(-f.heading).toFloat(), 0f, 1f, 0f)
        Matrix.rotateM(model, 0, Math.toDegrees(f.path).toFloat(), 1f, 0f, 0f)
        Matrix.rotateM(model, 0, Math.toDegrees(-f.bank).toFloat(), 0f, 0f, 1f)
        draw(1)

        info = Info((f.speed * 3.6).roundToInt(), y.roundToInt().coerceAtLeast(0), f.power.toFloat(), f.state, f.z)
    }
}
