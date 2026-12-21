package com.varuna.openfuel.core.parse

import com.varuna.openfuel.core.brand.BrandCatalog
import com.varuna.openfuel.core.model.Fuel
import com.varuna.openfuel.core.model.Station
import com.varuna.openfuel.core.net.Endpoints
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class OfficialApiException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** One response of the official API, already parsed. */
data class OfficialSnapshot(
    /** `Fecha` of the response: local Spanish time, no zone. */
    val publishedAt: LocalDateTime?,
    val stations: List<Station>,
    /** Station objects that could not be read (no id or no coordinates). */
    val skipped: Int,
    /** The Ministry did not answer: this is the copy in the project's `archive` branch. */
    val fromArchive: Boolean = false,
)

/**
 * Reads `ServiciosRESTCarburantes` responses.
 *
 * Keys are looked up by their exact string — `Rótulo`, `Longitud (WGS84)`,
 * `C.P.` — because they carry accents, spaces and punctuation. See
 * openfuel-docs/research/01-api-oficial.md §3 for every field.
 */
object OfficialApiParser {
    // "23/09/2026 9:32:44": the hour is not zero-padded.
    private val FECHA: DateTimeFormatter = DateTimeFormatter.ofPattern("d/M/yyyy H:mm:ss")

    fun parse(body: String, catalog: BrandCatalog = BrandCatalog.default): OfficialSnapshot {
        val root = envelope(body)
        val list = root.array("ListaEESSPrecio") ?: throw OfficialApiException("ListaEESSPrecio missing")
        var skipped = 0
        val stations = list.mapNotNull { element ->
            val parsed = (element as? JsonObject)?.let { runCatching { readStation(it, catalog) }.getOrNull() }
            if (parsed == null) skipped++
            parsed
        }
        return OfficialSnapshot(parseFecha(root.string("Fecha")), stations, skipped)
    }

    /**
     * Reads a product-filtered response (`…FiltroProvinciaProducto…`), where the
     * price is the single field `PrecioProducto`. Only ids and prices are
     * needed for history, so nothing else is required to be present.
     */
    fun parseProductPrices(body: String): Map<String, Double> {
        val list = envelope(body).array("ListaEESSPrecio") ?: throw OfficialApiException("ListaEESSPrecio missing")
        return buildMap {
            for (element in list) {
                val o = element as? JsonObject ?: continue
                val id = o.string("IDEESS")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val price = SpanishNumbers.parseOrNull(o.string("PrecioProducto"))?.takeIf { it > 0 } ?: continue
                put(id, price)
            }
        }
    }

    /**
     * Coordinates checked against Spain (Canarias included). On 2026-09-23 the
     * national list had three stations at 0,0 and one (Tui) with latitude and
     * longitude swapped, which drew it in Tanzania and made the map frame the
     * world. Swapped pairs are put right; anything else outside is dropped.
     */
    fun coordinates(lat: Double?, lon: Double?): Pair<Double, Double>? {
        if (lat == null || lon == null) return null
        fun inSpain(la: Double, lo: Double) = la in 27.0..44.5 && lo in -19.0..5.0
        return when {
            inSpain(lat, lon) -> lat to lon
            inSpain(lon, lat) -> lon to lat
            else -> null
        }
    }

    fun parseFecha(raw: String?): LocalDateTime? =
        raw?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDateTime.parse(it, FECHA) }.getOrNull() }

    /**
     * Reads the `archive` branch fallback (`stations.json` + `latest.json`).
     * [allowedProvinces] is empty for AllSpain.
     */
    fun parseArchive(
        stationsBody: String,
        latestBody: String,
        allowedProvinces: Set<String>,
        catalog: BrandCatalog = BrandCatalog.default,
    ): OfficialSnapshot {
        val latest = try {
            Json.parseToJsonElement(latestBody.withoutBom()).jsonObject
        } catch (e: Exception) {
            throw OfficialApiException("Archive latest.json is not a JSON object", e)
        }
        val stationsRoot = try {
            Json.parseToJsonElement(stationsBody.withoutBom()).jsonObject
        } catch (e: Exception) {
            throw OfficialApiException("Archive stations.json is not a JSON object", e)
        }
        val pricesByStation = mutableMapOf<String, MutableMap<Fuel, Double>>()
        val fuelsObj = latest.obj("fuels") ?: throw OfficialApiException("Archive fuels missing")
        for ((fuelName, rawMap) in fuelsObj) {
            val fuel = Fuel.fromName(fuelName) ?: continue
            val map = rawMap as? JsonObject ?: continue
            for ((sid, rawPrice) in map) {
                val price = (rawPrice as? JsonPrimitive)?.doubleOrNull ?: continue
                if (price > 0) pricesByStation.getOrPut(sid) { mutableMapOf() }[fuel] = price
            }
        }
        val stations = buildList {
            for ((id, elem) in stationsRoot) {
                val o = elem as? JsonObject ?: continue
                val provinceId = Endpoints.pad(o.string("provinceId").orEmpty())
                if (allowedProvinces.isNotEmpty() && provinceId !in allowedProvinces) continue
                val (lat, lon) = coordinates(o.double("lat"), o.double("lon")) ?: continue
                val sign = o.string("sign")?.trim().orEmpty()
                add(
                    Station(
                        id = id,
                        sign = sign,
                        brand = catalog.classify(sign),
                        address = o.string("address")?.trim().orEmpty(),
                        locality = o.string("locality")?.trim().orEmpty(),
                        municipality = o.string("municipality")?.trim().orEmpty(),
                        province = o.string("province")?.trim().orEmpty(),
                        provinceId = provinceId,
                        ccaaId = Endpoints.pad(o.string("ccaaId").orEmpty()),
                        postalCode = o.string("postalCode")?.trim().orEmpty(),
                        lat = lat,
                        lon = lon,
                        schedule = o.string("schedule")?.trim().orEmpty(),
                        roadSide = "",
                        prices = pricesByStation[id].orEmpty(),
                    ),
                )
            }
        }
        if (stations.isEmpty()) throw OfficialApiException("Empty archive snapshot")
        return OfficialSnapshot(parseFecha(latest.string("published")), stations, skipped = 0, fromArchive = true)
    }

    private fun envelope(body: String): JsonObject {
        val root = try {
            Json.parseToJsonElement(body.withoutBom()).jsonObject
        } catch (e: Exception) {
            throw OfficialApiException("Response is not a JSON object", e)
        }
        val result = root.string("ResultadoConsulta")
        if (result != null && result != "OK") throw OfficialApiException("ResultadoConsulta=$result")
        return root
    }

    private fun readStation(o: JsonObject, catalog: BrandCatalog): Station {
        val id = requireNotNull(o.string("IDEESS")?.trim()?.takeIf { it.isNotEmpty() }) { "IDEESS" }
        val (lat, lon) = requireNotNull(
            coordinates(SpanishNumbers.parseOrNull(o.string("Latitud")), SpanishNumbers.parseOrNull(o.string("Longitud (WGS84)"))),
        ) { "coordinates" }
        val prices = buildMap {
            for (fuel in Fuel.entries) {
                val price = SpanishNumbers.parseOrNull(o.string(fuel.apiField)) ?: continue
                if (price > 0) put(fuel, price)
            }
        }
        val sign = o.string("Rótulo")?.trim().orEmpty()
        return Station(
            id = id,
            sign = sign,
            brand = catalog.classify(sign),
            address = o.string("Dirección")?.trim().orEmpty(),
            locality = o.string("Localidad")?.trim().orEmpty(),
            municipality = o.string("Municipio")?.trim().orEmpty(),
            province = o.string("Provincia")?.trim().orEmpty(),
            provinceId = o.string("IDProvincia")?.trim().orEmpty(),
            ccaaId = o.string("IDCCAA")?.trim().orEmpty(),
            postalCode = o.string("C.P.")?.trim().orEmpty(),
            lat = lat,
            lon = lon,
            schedule = o.string("Horario")?.trim().orEmpty(),
            roadSide = o.string("Margen")?.trim().orEmpty(),
            prices = prices,
        )
    }
}
