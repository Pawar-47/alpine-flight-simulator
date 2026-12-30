package alpine.flight

import android.content.Context

/** SharedPreferences-backed flight history. In-memory operations remain synchronous. */
class LogbookStore(context: Context?) {
    private val prefs = context?.getSharedPreferences("alpine_flight_log", Context.MODE_PRIVATE)
    private val log = FlightLog()
    @Volatile var version = 0
        private set

    init {
        if (prefs != null) {
            log.replaceAll(LogbookFormat.decode(prefs.getString("records", "") ?: ""))
        }
    }

    @Synchronized
    fun add(record: FlightRecord) {
        log.add(record)
        save()
        version++
    }

    @Synchronized
    fun all(): List<FlightRecord> = log.all()

    @Synchronized
    fun clear() {
        log.clear()
        save()
        version++
    }

    private fun save() {
        prefs?.edit()?.putString("records", LogbookFormat.encode(log.all()))?.apply()
    }
}
