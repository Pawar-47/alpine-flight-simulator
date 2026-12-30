package alpine.flight

data class FlightRecord(
    val time: Long,
    val duration: Int,
    val distanceMeters: Int,
    val maxAltitude: Int,
    val topSpeedKph: Int,
    val rings: Int,
    val outcome: String
)

/** Plain-text persistence format so the logbook can round-trip without Android dependencies. */
object LogbookFormat {
    private const val FIELDS = 7

    fun encode(records: List<FlightRecord>): String = records.joinToString("\n") { r ->
        listOf(r.time, r.duration, r.distanceMeters, r.maxAltitude, r.topSpeedKph, r.rings)
            .joinToString("|") + "|" + r.outcome.replace('|', ' ').replace('\n', ' ').replace('\r', ' ')
    }

    fun decode(text: String): List<FlightRecord> = text.lineSequence().mapNotNull { raw ->
        val line = raw.trim()
        if (line.isEmpty()) return@mapNotNull null
        val parts = line.split('|')
        if (parts.size != FIELDS) return@mapNotNull null
        val n = LongArray(6)
        for (i in 0..5) n[i] = parts[i].toLongOrNull() ?: return@mapNotNull null
        FlightRecord(
            n[0], n[1].toInt(), n[2].toInt(), n[3].toInt(), n[4].toInt(), n[5].toInt(),
            parts[6].ifBlank { "Paused" }
        )
    }.toList()
}

class FlightLog(private val limit: Int = 20) {
    private val items = mutableListOf<FlightRecord>()
    val size: Int get() = items.size

    fun add(record: FlightRecord) {
        items.add(0, record)
        while (items.size > limit) items.removeAt(items.size - 1)
    }

    fun all(): List<FlightRecord> = items.toList()

    fun replaceAll(records: List<FlightRecord>) {
        items.clear()
        items.addAll(records.take(limit))
    }

    fun clear() = items.clear()
}
