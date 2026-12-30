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
        floatArrayOf(
            .329f, .143f, -.9335f, 1.18f, .84f, .58f, 1f, .52f, .18f, 1f,
            1f, .76f, .61f, .18f, .42f, .82f, 1f, 1f, .48f, 1f,
            .035f, .23f, .30f, .48f, .59f, .78f
        ),
        floatArrayOf(
            .25f, .93f, -.27f, 1.18f, 1.13f, 1.02f, 1f, .96f, .86f, 1.1f,
            .68f, .82f, .96f, .10f, .36f, .80f, 1.05f, .68f, .58f, .72f,
            .02f, .20f, .30f, .58f, .72f, .90f
        ),
        floatArrayOf(
            -.78f, .10f, -.617f, 1.25f, .68f, .38f, 1f, .38f, .12f, 1.05f,
            1f, .55f, .34f, .14f, .24f, .55f, .78f, 1.25f, .46f, .95f,
            .03f, .16f, .22f, .58f, .46f, .50f
        ),
        floatArrayOf(
            .25f, .32f, -.915f, .80f, .82f, .80f, .85f, .82f, .74f, .65f,
            .78f, .81f, .80f, .43f, .56f, .67f, .95f, 2.8f, .34f, .40f,
            .032f, .16f, .20f, .64f, .70f, .75f
        ),
        floatArrayOf(
            .20f, .26f, -.945f, .55f, .61f, .72f, .58f, .64f, .74f, .55f,
            .38f, .44f, .50f, .12f, .18f, .26f, .68f, 3.4f, .28f, 1.9f,
            .018f, .085f, .115f, .33f, .40f, .48f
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
