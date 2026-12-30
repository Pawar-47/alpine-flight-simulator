package alpine.flight

data class Checkpoint(val x: Double, val y: Double, val z: Double, val radius: Double)

/** Ordered scenic checkpoints through the valley. Pure gameplay state, no Android imports. */
class Tour {
    val points = listOf(
        Checkpoint(0.0, 165.0, -600.0, 48.0),
        Checkpoint(-110.0, 155.0, -1000.0, 46.0),
        Checkpoint(90.0, 160.0, -1500.0, 48.0),
        Checkpoint(260.0, 225.0, -2200.0, 52.0),
        Checkpoint(640.0, 400.0, -3000.0, 60.0),
        Checkpoint(280.0, 310.0, -3650.0, 54.0),
        Checkpoint(0.0, 205.0, -1900.0, 52.0),
        Checkpoint(-80.0, 170.0, -450.0, 48.0)
    )
    var current = 0
        private set
    var elapsed = 0f
        private set
    var complete = false
        private set
    var pulseCount = 0
        private set

    val count: Int get() = points.size

    fun reset() {
        current = 0
        elapsed = 0f
        complete = false
    }

    /** Advances the timer and checks the next ring. Returns true when a ring is crossed. */
    fun update(flight: Flight, dt: Float): Boolean {
        if (complete || flight.state.isNotEmpty()) return false
        elapsed += dt
        val p = points[current]
        val dx = flight.x - p.x
        val dy = flight.y - p.y
        val dz = flight.z - p.z
        if (dx * dx + dy * dy + dz * dz < p.radius * p.radius) {
            current++
            pulseCount++
            if (current >= points.size) complete = true
            return true
        }
        return false
    }

    companion object {
        const val COUNT = 8
    }
}
