package io.github.daniel3886.rootadblocker

/**
 * Turns the blocker's raw log and its recent blocked queries into short,
 * plain-language events for the Control tab.
 */
object ActivityLog {

    data class Event(val at: Long?, val text: String)

    private val logLine = Regex("""^(\d{4}-\d{2}-\d{2}T\S+)\s+(INFO|WARN|ERROR)\s.*?\s:\s(.*)$""")
    private val loaded = Regex("""^Loaded (\d+) domains into the static blocklist""")
    private val listening = Regex("""listening on UDP port (\d+)""")

    fun fromLog(log: String): List<Event> = log.lineSequence().mapNotNull(::parseLine).toList()

    fun parseLine(line: String): Event? {
        val match = logLine.find(line.trim()) ?: return null
        val (time, level, message) = match.destructured
        val text = loaded.find(message)?.let { "Loaded ${it.groupValues[1]} domains from the blocklist" }
            ?: listening.find(message)?.let { "Listening for DNS lookups on port ${it.groupValues[1]}" }
            ?: when {
                message.startsWith("Started ") -> "Blocking started"
                level == "ERROR" -> "Error: $message"
                level == "WARN" -> "Warning: $message"
                else -> return null
            }
        return Event(Times.parseMillis(time), text)
    }

    fun fromQueries(queries: List<ApiClient.QueryEntry>): List<Event> = queries
        .filter { it.blocked }
        .map { Event(Times.parseMillis(it.timestamp), "Blocked ${it.domain} for ${it.clientIp}") }

    /** Both sources, oldest first, keeping the newest [limit] events. */
    fun merge(log: List<Event>, queries: List<Event>, limit: Int = 30): List<Event> =
        (log + queries).sortedBy { it.at ?: 0L }.takeLast(limit)

    fun render(events: List<Event>): String =
        events.joinToString("\n") { "${Times.format(it.at, "HH:mm:ss")}  ${it.text}" }
}
