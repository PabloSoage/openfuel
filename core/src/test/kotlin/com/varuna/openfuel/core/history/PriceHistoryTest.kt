package com.varuna.openfuel.core.history

import com.varuna.openfuel.core.model.Fuel
import com.varuna.openfuel.core.net.HttpClient
import com.varuna.openfuel.core.net.HttpResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.GZIPOutputStream

class PriceHistoryTest {
    private fun gz(text: String): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()

    // Three days of 2007 (the year has 365), as tools/history/build.py writes them.
    private fun days(vararg first: Int) = (first.toList() + List(365 - first.size) { 0 }).joinToString(",", "[", "]")

    private val files = mapOf(
        "2007/national.json.gz" to """{"average":{"GOA":${days(1000, 0, 1010)}},"days":365,"last":2,"year":2007}""",
        "2007/provinces.json.gz" to """{"average":{"36":{"GOA":${days(990, 995, 0)}}},"days":365,"last":2,"year":2007}""",
        "2007/36.json.gz" to """{"days":365,"province":"36","stations":{
            "1":{"lat":42.0,"lon":-8.0,"prices":{"GOA":${days(980, 0, 0)}},"sign":"A {brace} \"quoted\""},
            "12":{"lat":42.1,"lon":-8.1,"prices":{"G95E5":${days(1100, 1100, 1101)},"GOA":${days(970, 971, 972)}},"sign":"B"}},"year":2007}""",
    )

    private val requested = mutableListOf<String>()

    private val http = HttpClient { url, _ ->
        requested += url
        val body = files[url.substringAfter("history-")]
        if (body == null) HttpResponse(404, ByteArray(0), null) else HttpResponse(200, gz(body), "application/gzip")
    }

    private class MemoryCache : HistoryCache {
        val files = mutableMapOf<String, ByteArray>()
        override fun read(name: String, maxAgeMs: Long?) = files[name]
        override fun write(name: String, bytes: ByteArray) { files[name] = bytes }
    }

    private val cache = MemoryCache()
    private val history = PriceHistory(http, cache) { LocalDate.of(2008, 3, 1) }

    @Test fun `national average skips days without data`() {
        val points = history.national(2007, Fuel.GOA)!!
        assertEquals(listOf(HistoryPoint(LocalDate.of(2007, 1, 1), 1.0), HistoryPoint(LocalDate.of(2007, 1, 3), 1.01)), points)
    }

    @Test fun `province and station series`() {
        assertEquals(2, history.province(2007, "36", Fuel.GOA)!!.size)
        val station = history.station(2007, "36", "12", Fuel.GOA)!!
        assertEquals(listOf(0.970, 0.971, 0.972), station.map { it.price })
        // "1" must not match inside "12", and braces inside strings must not end the object early.
        assertEquals(listOf(0.980), history.station(2007, "36", "1", Fuel.GOA)!!.map { it.price })
        assertTrue(history.station(2007, "36", "999", Fuel.GOA)!!.isEmpty())
    }

    @Test fun `a year without a package is null, and years joins what there is`() {
        assertNull(history.national(2008, Fuel.GOA))
        assertEquals(2, history.years(2000) { history.national(it, Fuel.GOA) }.size)
    }

    @Test fun `past years are downloaded once`() {
        history.national(2007, Fuel.GOA)
        PriceHistory(http, cache) { LocalDate.of(2008, 3, 1) }.national(2007, Fuel.GOA)
        assertEquals(1, requested.count { it.endsWith("history-2007/national.json.gz") })
    }

    @Test fun `latest national falls back to last year early in the year`() {
        assertEquals(HistoryPoint(LocalDate.of(2007, 1, 3), 1.01), history.latestNational(Fuel.GOA))
    }

    @Test fun `monthly means are dated the 15th`() {
        val m = PriceHistory.monthly(
            listOf(HistoryPoint(LocalDate.of(2007, 1, 1), 1.0), HistoryPoint(LocalDate.of(2007, 1, 31), 1.2), HistoryPoint(LocalDate.of(2007, 2, 1), 2.0)),
        )
        assertEquals(listOf(LocalDate.of(2007, 1, 15), LocalDate.of(2007, 2, 15)), m.map { it.day })
        assertEquals(1.1, m.first().price, 1e-9)
    }
}
