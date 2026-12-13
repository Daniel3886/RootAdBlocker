package io.github.daniel3886.rootadblocker

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ActivityLogTest {

    private fun line(level: String, message: String, time: String = "2025-12-13T12:00:00.000Z") =
        "$time  $level 4242 --- [dns-sinkhole] [           main] c.a.d.blocklist.BlocklistService         : $message"

    @Test
    fun `turns known log lines into plain events`() {
        assertEquals(
            "Loaded 81234 domains from the blocklist",
            ActivityLog.parseLine(line("INFO", "Loaded 81234 domains into the static blocklist from blocklist"))?.text,
        )
        assertEquals(
            "Listening for DNS lookups on port 53",
            ActivityLog.parseLine(line("INFO", "DNS sinkhole listening on UDP port 53"))?.text,
        )
        assertEquals(
            "Blocking started",
            ActivityLog.parseLine(line("INFO", "Started DnsSinkholeApplication in 41.2 seconds (process running for 43.0)"))?.text,
        )
    }

    @Test
    fun `keeps warnings and errors and drops other info lines`() {
        assertEquals("Error: DNS listener crashed", ActivityLog.parseLine(line("ERROR", "DNS listener crashed"))?.text)
        assertEquals("Warning: Upstream lookup failed", ActivityLog.parseLine(line("WARN", "Upstream lookup failed"))?.text)
        assertNull(ActivityLog.parseLine(line("INFO", "Tomcat started on port 8080 (http)")))
        assertNull(ActivityLog.parseLine("=== Started from the app at Sat Dec 13 12:00:00 UTC 2025 ==="))
        assertNull(ActivityLog.parseLine("    at java.base/java.lang.Thread.run(Thread.java:1583)"))
    }

    @Test
    fun `lists only blocked queries`() {
        val events = ActivityLog.fromQueries(
            listOf(
                ApiClient.QueryEntry("ads.example.com", "192.168.1.23", true, "2025-12-13T12:00:05Z"),
                ApiClient.QueryEntry("www.example.com", "192.168.1.23", false, "2025-12-13T12:00:06Z"),
            ),
        )
        assertEquals(listOf("Blocked ads.example.com for 192.168.1.23"), events.map { it.text })
    }

    @Test
    fun `merges both sources in time order and keeps the newest`() {
        val log = ActivityLog.fromLog(
            listOf(
                line("INFO", "Started DnsSinkholeApplication in 41.2 seconds", "2025-12-13T13:00:00.000+01:00"),
                line("INFO", "DNS sinkhole listening on UDP port 53", "2025-12-13T13:00:10.000+01:00"),
            ).joinToString("\n"),
        )
        val queries = ActivityLog.fromQueries(
            listOf(ApiClient.QueryEntry("ads.example.com", "192.168.1.23", true, "2025-12-13T12:00:05Z")),
        )

        val merged = ActivityLog.merge(log, queries, limit = 2)

        assertEquals(
            listOf("Blocked ads.example.com for 192.168.1.23", "Listening for DNS lookups on port 53"),
            merged.map { it.text },
        )
    }
}
