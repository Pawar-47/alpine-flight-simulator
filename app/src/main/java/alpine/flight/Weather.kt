package alpine.flight

import kotlin.math.sqrt

/** Weather and lighting presets blended by the renderer. All values are renderer-ready floats. */
object Weather {
    const val SUN = 0
    const val LIGHT = 3
    const val GLOW = 6
    const val POWER = 9
    const val SKY_LOW = 10
    const val SKY_HIGH = 13
    const val AMBIENT = 16
    const val FOG = 17
    const val CLOUD = 18
    const val WAVES = 19
    const val WATER = 20
    const val FOG_TINT = 23
    const val COUNT = 26

    val names = arrayOf("Sunrise", "Clear Noon", "Golden Hour", "Mist", "Storm")

    private val presets = arrayOf(
        // Sunrise: low warm sun, pale horizon, natural blue zenith.
        floatArrayOf(
            -.32f, .17f, -.932f, 1.14f, .88f, .66f, 1f, .55f, .22f, .90f,
            .98f, .78f, .64f, .22f, .40f, .72f, .78f, 1.15f, .46f, .88f,
            .03f, .16f, .20f, .66f, .64f, .67f
        ),
        // Clear Noon: bright natural daylight, deep teal water, sparse cumulus.
        floatArrayOf(
            .28f, .92f, -.27f, 1.38f, 1.30f, 1.17f, 1f, .95f, .82f, 1.32f,
            .72f, .84f, .94f, .10f, .32f, .68f, 1.06f, .62f, .56f, .70f,
            .015f, .13f, .20f, .60f, .72f, .84f
        ),
        // Golden Hour: amber sun with clear blue upper sky and neutral haze.
        floatArrayOf(
            -.82f, .12f, -.56f, 1.30f, .84f, .50f, 1f, .56f, .24f, 1.05f,
            .96f, .72f, .50f, .15f, .30f, .58f, .84f, 1.30f, .47f, .92f,
            .025f, .12f, .16f, .62f, .58f, .56f
        ),
        // Mist: soft overcast light, thick layered haze.
        floatArrayOf(
            .25f, .34f, -.905f, .86f, .88f, .91f, 1f, .90f, .89f, .72f,
            .82f, .86f, .88f, .42f, .54f, .66f, .94f, 2.9f, .36f, .45f,
            .025f, .105f, .13f, .68f, .74f, .77f
        ),
        // Storm: dark neutral light, heavy cloud deck, steep wind waves.
        floatArrayOf(
            .20f, .28f, -.94f, .64f, .69f, .76f, 1f, .74f, .80f, .58f,
            .44f, .50f, .56f, .14f, .20f, .28f, .72f, 3.4f, .30f, 1.9f,
            .015f, .065f, .085f, .38f, .43f, .47f
        )
    )

    fun preset(index: Int): FloatArray = presets[index.mod(names.size)].copyOf()

    fun blend(current: FloatArray, target: FloatArray, amount: Float) {
        val a = amount.coerceIn(0f, 1f)
        for (i in 0 until COUNT) current[i] += (target[i] - current[i]) * a
        normalizeSun(current)
    }

    fun normalizeSun(v: FloatArray) {
        val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (l > 1e-5f) {
            v[0] /= l
            v[1] /= l
            v[2] /= l
        }
    }
}
