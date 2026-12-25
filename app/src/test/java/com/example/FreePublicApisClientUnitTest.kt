package com.example

import com.example.engines.AgentSkillsRegistry
import com.example.engines.FreePublicApisClient
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FreePublicApisClientUnitTest {

    private lateinit var server: HttpServer
    private lateinit var apiClient: FreePublicApisClient

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/geo/search") { ex ->
            val body = JSONObject().put(
                "results",
                JSONArray().put(
                    JSONObject()
                        .put("name", "Patna")
                        .put("country", "India")
                        .put("latitude", 25.5941)
                        .put("longitude", 85.1376)
                )
            ).toString()
            sendJson(ex, body)
        }
        server.createContext("/weather/forecast") { ex ->
            val body = JSONObject().put(
                "current",
                JSONObject()
                    .put("temperature_2m", 29.4)
                    .put("apparent_temperature", 31.0)
                    .put("relative_humidity_2m", 58)
                    .put("weather_code", 1)
                    .put("wind_speed_10m", 8.5)
            ).toString()
            sendJson(ex, body)
        }
        server.createContext("/fx/latest") { ex ->
            val body = JSONObject()
                .put("date", "2026-12-24")
                .put("rates", JSONObject().put("INR", 845.25))
                .toString()
            sendJson(ex, body)
        }
        server.createContext("/dict/kotlin") { ex ->
            val body = JSONArray().put(
                JSONObject().put(
                    "meanings",
                    JSONArray().put(
                        JSONObject()
                            .put("partOfSpeech", "noun")
                            .put(
                                "definitions",
                                JSONArray().put(
                                    JSONObject()
                                        .put("definition", "A modern statically typed programming language.")
                                        .put("example", "Maya AI is written in Kotlin.")
                                )
                            )
                    )
                )
            ).toString()
            sendJson(ex, body)
        }
        server.createContext("/wiki/India") { ex ->
            val body = JSONObject()
                .put("title", "India")
                .put("extract", "India is a country in South Asia and the world's most populous nation.")
                .toString()
            sendJson(ex, body)
        }
        server.createContext("/country/India") { ex ->
            val body = JSONArray().put(
                JSONObject()
                    .put("name", JSONObject().put("common", "India"))
                    .put("capital", JSONArray().put("New Delhi"))
                    .put("region", "Asia")
                    .put("population", 1428627663L)
                    .put("currencies", JSONObject().put("INR", JSONObject().put("name", "Indian rupee")))
            ).toString()
            sendJson(ex, body)
        }
        server.createContext("/crypto/simple/price") { ex ->
            val body = JSONObject().put(
                "bitcoin",
                JSONObject()
                    .put("inr", 8250000.0)
                    .put("usd", 98000.0)
                    .put("usd_24h_change", 2.45)
            ).toString()
            sendJson(ex, body)
        }
        server.createContext("/joke/Any") { ex ->
            val body = JSONObject()
                .put("type", "twopart")
                .put("setup", "Why do programmers prefer dark mode?")
                .put("delivery", "Because light attracts bugs.")
                .toString()
            sendJson(ex, body)
        }
        server.createContext("/hn/topstories.json") { ex ->
            sendJson(ex, "[101, 102]")
        }
        server.createContext("/hn/item/101.json") { ex ->
            sendJson(ex, JSONObject().put("title", "Android 15 Performance Tips").toString())
        }
        server.createContext("/hn/item/102.json") { ex ->
            sendJson(ex, JSONObject().put("title", "Open Source AI Agents Guide").toString())
        }
        server.createContext("/advice/advice") { ex ->
            sendJson(ex, JSONObject().put("slip", JSONObject().put("advice", "Ship small things every day.")).toString())
        }
        server.createContext("/facts/random") { ex ->
            sendJson(ex, JSONObject().put("text", "Honey never spoils.").toString())
        }
        server.start()
        val root = "http://127.0.0.1:${server.address.port}"
        apiClient = FreePublicApisClient(
            baseUrls = FreePublicApisClient.BaseUrls(
                openMeteoGeo = "$root/geo",
                openMeteoForecast = "$root/weather",
                frankfurter = "$root/fx",
                dictionary = "$root/dict",
                wikipedia = "$root/wiki",
                restCountries = "$root/country",
                coinGecko = "$root/crypto",
                jokeApi = "$root/joke",
                hackerNews = "$root/hn",
                adviceSlip = "$root/advice",
                uselessFacts = "$root/facts"
            )
        )
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `all 10 free public APIs parse real JSON responses cleanly`() = runBlocking {
        assertTrue(apiClient.getWeather("Patna").contains("29.4°C"))
        assertTrue(apiClient.convertCurrency(10.0, "USD", "INR").contains("845.25 INR"))
        assertTrue(apiClient.defineWord("kotlin").contains("statically typed programming language"))
        assertTrue(apiClient.getWikiSummary("India").contains("South Asia"))
        assertTrue(apiClient.getCountryInfo("India").contains("New Delhi"))
        assertTrue(apiClient.getCryptoPrice("btc").contains("98,000.00"))
        assertTrue(apiClient.getRandomJoke().contains("light attracts bugs"))
        assertTrue(apiClient.getTopTechNews(2).contains("Android 15 Performance Tips"))
        assertTrue(apiClient.getRandomAdvice().contains("Ship small things every day."))
        assertTrue(apiClient.getFunFact().contains("Honey never spoils."))
    }

    @Test
    fun `input validation guards currency and dictionary endpoints`() = runBlocking {
        assertTrue(apiClient.convertCurrency(5.0, "INVALID", "INR").contains("3-letter"))
        assertTrue(apiClient.defineWord("../../etc").contains("valid English word"))
        assertEquals("ethereum", FreePublicApisClient.resolveCryptoId("eth price"))
    }

    @Test
    fun `free public APIs pack skill passes dependency validation`() {
        val spec = AgentSkillsRegistry.builtInSkills.first { it.skillId == "skill_free_public_apis" }
        val report = AgentSkillsRegistry.validateSkill(spec, AgentSkillsRegistry.defaultAvailableComponents())
        assertTrue(report.isValid)
    }

    private fun sendJson(ex: com.sun.net.httpserver.HttpExchange, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(200, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
