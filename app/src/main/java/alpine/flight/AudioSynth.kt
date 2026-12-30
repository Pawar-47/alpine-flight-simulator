package alpine.flight

import kotlin.math.exp
import kotlin.math.sin

/** Procedural engine, wind, stall warning, impact and checkpoint audio. No sample assets. */
class AudioSynth(private val sampleRate: Int = 44100) {
    @Volatile var targetPower = .6f
    @Volatile var targetSpeed = 65f
    @Volatile var targetStalled = false
    @Volatile var targetActive = true
    @Volatile var muted = false
    @Volatile private var pendingImpact = 0
    @Volatile private var pendingChime = 0

    private var power = .6f
    private var speed = 65f
    private var phase = 0f
    private var propPhase = 0f
    private var windLp = 0f
    private var windLp2 = 0f
    private var stallPhase = 0f
    private var stallGate = 0f
    private var impactEnv = 0f
    private var impactPhase = 0f
    private var impactWater = false
    private var chimeEnv = 0f
    private var chimePhase = 0f
    private var chimeFreq = 880f
    private var seed = 123456789

    fun impact(water: Boolean) {
        pendingImpact = if (water) 2 else 1
    }

    fun checkpoint(complete: Boolean) {
        pendingChime = if (complete) 2 else 1
    }

    fun fill(out: ShortArray, count: Int = out.size) {
        val dt = 1f / sampleRate
        val tau = TAU
        val tp = targetPower
        val ts = targetSpeed
        val active = targetActive
        val stallWarning = targetStalled
        val mute = muted
        val imp = pendingImpact
        if (imp != 0) {
            pendingImpact = 0
            impactEnv = if (imp == 2) .65f else .8f
            impactPhase = 0f
            impactWater = imp == 2
        }
        val chime = pendingChime
        if (chime != 0) {
            pendingChime = 0
            chimeEnv = .9f
            chimeFreq = if (chime == 2) 1320f else 880f
            chimePhase = 0f
        }
        var p = power
        var sp = speed
        var ph = phase
        var pp = propPhase
        var wl = windLp
        var wl2 = windLp2
        var stallPh = stallPhase
        var gate = stallGate
        var impEnv = impactEnv
        var impPh = impactPhase
        var chEnv = chimeEnv
        var chPh = chimePhase
        val smooth = 1f - exp(-dt * 6f)
        for (i in 0 until count) {
            p += (tp - p) * smooth
            sp += (ts - sp) * smooth
            var sample = 0f
            if (active) {
                val f = 54f + p * 106f
                ph += tau * f * dt
                if (ph > tau) ph -= tau
                pp += tau * (18f + p * 38f) * dt
                if (pp > tau) pp -= tau
                val eng = sin(ph) + .42f * sin(2f * ph) + .22f * sin(3f * ph) + .12f * sin(.5f * ph)
                sample += eng * (.045f + .15f * p) * (.72f + .28f * sin(pp))
                seed = seed * 1664525 + 1013904223
                val n = ((seed ushr 8) and 0xffff) / 32768f - 1f
                wl += (n - wl) * (.045f + .1f * p)
                wl2 += (wl - wl2) * .5f
                val sn = ((sp - 25f) / 65f).coerceIn(0f, 1f)
                sample += wl2 * (.20f * sn * sn * (.65f + .35f * p) * 2.2f)
                if (stallWarning) {
                    stallPh += tau * 640f * dt
                    if (stallPh > tau) stallPh -= tau
                    gate += dt
                    if (gate > .25f) gate -= .25f
                    if (gate < .15f) sample += sin(stallPh) * .075f
                }
            }
            if (impEnv > .0005f) {
                impEnv *= exp(-dt * 5.2f)
                impPh += tau * (if (impactWater) 48f else 34f) * dt
                if (impPh > tau) impPh -= tau
                sample += (sin(impPh) * .5f + wl * .6f) * impEnv
            }
            if (chEnv > .0005f) {
                chEnv *= exp(-dt * 4.5f)
                chPh += tau * chimeFreq * dt
                if (chPh > tau) chPh -= tau
                sample += (sin(chPh) + .28f * sin(2f * chPh)) * chEnv * .19f
            }
            if (mute) sample = 0f
            out[i] = (sample.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
        power = p
        speed = sp
        phase = ph
        propPhase = pp
        windLp = wl
        windLp2 = wl2
        stallPhase = stallPh
        stallGate = gate
        impactEnv = impEnv
        impactPhase = impPh
        chimeEnv = chEnv
        chimePhase = chPh
    }

    private companion object {
        const val TAU = 6.2831855f
    }
}
