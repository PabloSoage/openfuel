package com.varuna.openfuel.core.history

import com.varuna.openfuel.core.model.Fuel
import com.varuna.openfuel.core.net.HttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.util.zip.GZIPInputStream

/** A day and a price in €/l. */
data class HistoryPoint(val day: LocalDate, val price: Double)

/** Where downloaded packages are kept between runs. */
interface HistoryCache {
    /** The file if cached, and younger than [maxAgeMs] when that is given. */
    fun read(name: String, maxAgeMs: Long?): ByteArray?
    fun write(name: String, bytes: ByteArray)
}

/**
 * The Ministry's price history since 2007, as packaged once a year by
 * tools/history/build.py into the GitHub releases `history-YYYY`:
 * national and provincial daily averages, and every station's daily prices,
 * one file per province. Past years never change, so they are downloaded once;
 * the current year is refreshed every few hours. Blocking.
 */
class PriceHistory(
    private val http: HttpClient,
    private val cache: HistoryCache,
    private val today: () -> LocalDate,
) {
    private val memory = object : LinkedHashMap<String, String>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 6
    }

    /** Daily national average of [fuel] in [year]; null if that year has no package. */
    fun national(year: Int, fuel: Fuel): List<HistoryPoint>? =
        text(year, "national.json.gz")?.let { series(year, root(it).obj("average"), fuel) }

    /** Daily average of [fuel] in one province. */
    fun province(year: Int, provinceId: String, fuel: Fuel): List<HistoryPoint>? =
        text(year, "provinces.json.gz")?.let { series(year, root(it).obj("average")?.obj(provinceId), fuel) }

    /** Daily prices of [fuel] at one station; empty if the station did not sell it that year. */
    fun station(year: Int, provinceId: String, stationId: String, fuel: Fuel): List<HistoryPoint>? {
        val body = text(year, "${provinceId.padStart(2, '0')}.json.gz") ?: return null
        val station = stationObject(body, stationId) ?: return emptyList()
        return series(year, Json.parseToJsonElement(station).jsonObject.obj("prices"), fuel)
    }

    /** The newest national average: the last day of the current year's package (or last year's, early on). */
    fun latestNational(fuel: Fuel): HistoryPoint? {
        val year = today().year
        return (national(year, fuel)?.lastOrNull()) ?: national(year - 1, fuel)?.lastOrNull()
    }

    /** [load] for every year from [fromYear] to this one, joined; years without a package are skipped. */
    fun years(fromYear: Int, load: (Int) -> List<HistoryPoint>?): List<HistoryPoint> =
        (maxOf(fromYear, FIRST_YEAR)..today().year).flatMap { load(it).orEmpty() }

    private fun text(year: Int, file: String): String? {
        val name = "$year/$file"
        synchronized(memory) { memory[name] }?.let { return it }
        val current = year >= today().year
        // A past year is final: cached once, kept. This year's file grows every day.
        val fresh = cache.read(name, if (current) CURRENT_MAX_AGE_MS else null)
        val bytes = fresh ?: download(year, file)?.also { cache.write(name, it) } ?: cache.read(name, null) ?: return null
        val text = gunzip(bytes).toString(Charsets.UTF_8)
        synchronized(memory) { memory[name] = text }
        return text
    }

    private fun download(year: Int, file: String): ByteArray? {
        val response = runCatching { http.get(url(year, file), emptyMap()) }.getOrNull() ?: return null
        return response.body.takeIf { response.isSuccess && it.isNotEmpty() }
    }

    companion object {
        const val FIRST_YEAR = 2007
        private const val CURRENT_MAX_AGE_MS = 6L * 60 * 60 * 1000

        fun url(year: Int, file: String) =
            "https://github.com/PabloSoage/openfuel/releases/download/history-$year/$file"

        /** Mean per calendar month, dated the 15th: twenty years of days are too many points for a phone. */
        fun monthly(points: List<HistoryPoint>): List<HistoryPoint> =
            points.groupBy { it.day.withDayOfMonth(1) }
                .map { (month, list) -> HistoryPoint(month.withDayOfMonth(15), list.sumOf { it.price } / list.size) }
                .sortedBy { it.day }

        internal fun gunzip(bytes: ByteArray): ByteArray =
            if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
            } else {
                bytes
            }

        private fun root(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

        private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

        internal fun series(year: Int, byFuel: JsonObject?, fuel: Fuel): List<HistoryPoint> {
            val values = byFuel?.get(fuel.name) as? JsonArray ?: return emptyList()
            val start = LocalDate.of(year, 1, 1)
            return values.mapIndexedNotNull { i, v ->
                val mills = v.jsonPrimitive.intOrNull ?: 0
                if (mills > 0) HistoryPoint(start.plusDays(i.toLong()), mills / 1000.0) else null
            }
        }

        /**
         * The JSON object of one station, cut out of a province file without parsing the
         * whole file (Madrid's is several MB of numbers). Station keys are the only
         * `"<digits>":{` in it: the other keys are fuel names and station fields.
         */
        internal fun stationObject(text: String, stationId: String): String? {
            val stations = text.indexOf("\"stations\":{").takeIf { it >= 0 } ?: return null
            val key = "\"$stationId\":{"
            val at = text.indexOf(key, stations).takeIf { it >= 0 } ?: return null
            val open = at + key.length - 1
            var depth = 0
            var inString = false
            var i = open
            while (i < text.length) {
                val c = text[i]
                if (inString) {
                    if (c == '\\') i++ else if (c == '"') inString = false
                } else when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> if (--depth == 0) return text.substring(open, i + 1)
                }
                i++
            }
            return null
        }
    }
}
