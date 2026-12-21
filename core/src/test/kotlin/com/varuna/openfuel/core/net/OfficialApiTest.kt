package com.varuna.openfuel.core.net

import com.varuna.openfuel.core.Fixtures
import com.varuna.openfuel.core.model.Fuel
import com.varuna.openfuel.core.model.RegionSelection
import com.varuna.openfuel.core.parse.OfficialApiException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class OfficialApiTest {
    private val requested = mutableListOf<Pair<String, Map<String, String>>>()

    private fun api(code: Int = 200, body: String = Fixtures.text("official-current.json")) = OfficialApi(
        HttpClient { url, headers ->
            requested += url to headers
            HttpResponse(code, body.toByteArray(), "application/json")
        },
    )

    @Test fun `two provinces are two calls, merged without duplicates`() {
        val snapshot = api().current(RegionSelection.Provinces(setOf("36", "15")))
        assertEquals(2, requested.size)
        assertEquals(listOf("15", "36"), requested.map { it.first.substringAfterLast('/') })
        assertEquals(2, snapshot.stations.size)
        assertEquals(2, snapshot.skipped)
    }

    @Test fun `always asks for JSON`() {
        api().current(RegionSelection.AllSpain)
        assertEquals("application/json", requested.single().second["Accept"])
    }

    @Test(expected = OfficialApiException::class)
    fun `non-200 is an error`() {
        api(code = 503, body = "").current(RegionSelection.AllSpain)
    }

    @Test(expected = OfficialApiException::class)
    fun `empty station list is an error`() {
        api(body = """{"Fecha":"18/12/2026 16:33:00","ListaEESSPrecio":[],"ResultadoConsulta":"OK"}""")
            .current(RegionSelection.Communities(setOf("12")))
    }

    @Test fun `falls back to archive when official returns empty list`() {
        val stationsJson = """{
            "773":{"address":"AV. PORTUGAL","ccaaId":"12","lat":42.03,"locality":"TUI","lon":-8.65,"municipality":"Tui","postalCode":"36700","province":"PONTEVEDRA","provinceId":"36","schedule":"L-D: 24H","sign":"REPSOL"},
            "999":{"address":"CALLE ALCALA","ccaaId":"13","lat":40.42,"locality":"MADRID","lon":-3.70,"municipality":"Madrid","postalCode":"28001","province":"MADRID","provinceId":"28","schedule":"L-D: 24H","sign":"CEPSA"}
        }"""
        val latestJson = """{"date":"2026-12-18","fuels":{"GOA":{"773":1.549,"999":1.599}},"published":"18/12/2026 14:00:00"}"""
        val routingApi = OfficialApi(
            HttpClient { url, _ ->
                val body = when {
                    url == Endpoints.ARCHIVE_STATIONS -> stationsJson
                    url == Endpoints.ARCHIVE_LATEST -> latestJson
                    else -> """{"Fecha":"18/12/2026 17:45:00","ListaEESSPrecio":[],"ResultadoConsulta":"OK"}"""
                }
                HttpResponse(200, body.toByteArray(), "application/json")
            },
        )
        val snapshot = routingApi.current(RegionSelection.Provinces(setOf("36")))
        assertEquals(1, snapshot.stations.size)
        assertEquals("773", snapshot.stations.single().id)
        assertEquals(1.549, snapshot.stations.single().prices.getValue(Fuel.GOA), 0.0)
        assertEquals(java.time.LocalDateTime.of(2026, 12, 18, 14, 0, 0), snapshot.publishedAt)
        assertEquals(true, snapshot.fromArchive)
    }

    @Test fun `history of one province and product`() {
        val prices = api(body = Fixtures.text("official-history-product.json"))
            .historyPrices(LocalDate.of(2026, 9, 20), "36", Fuel.GOA)
        assertEquals(1.859, prices.getValue("773"), 0.0)
        org.junit.Assert.assertTrue(requested.single().first.endsWith("/FiltroProvinciaProducto/20-09-2026/36/4"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a fuel without IDProducto has no history`() {
        api().historyPrices(LocalDate.of(2026, 9, 20), "36", Fuel.GASOLINA_RENOVABLE)
    }
}
