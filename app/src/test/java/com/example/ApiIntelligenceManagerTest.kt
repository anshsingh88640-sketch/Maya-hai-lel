package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.intelligence.ApiAuthClass
import com.example.ai.intelligence.ApiIntelligenceManager
import com.example.ai.intelligence.ApiLifecycleStatus
import com.example.ai.intelligence.OpenApiSpecParser
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApiIntelligenceManagerTest {

    private lateinit var context: Context
    private var mockServer: HttpServer? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        mockServer?.stop(0)
        mockServer = null
    }

    @Test
    fun bundledCatalog_loadsVerifiedKeylessHttpsEntriesAndRoutesByIntent() = runBlocking {
        val manager = ApiIntelligenceManager(context)
        val stats = manager.getStats()
        assertTrue("Expected >1000 discovered raw APIs, got ${stats.discoveredRaw}", stats.discoveredRaw > 1000)
        assertTrue("Expected >400 live-verified keyless HTTPS APIs, got ${stats.loadedActiveCount}", stats.loadedActiveCount > 400)
        assertTrue("Expected >=25 categories, got ${stats.categoryCount}", stats.categoryCount >= 25)
        assertTrue("Expected API-key APIs tracked separately", stats.apiKeyRequired > 0)
        assertTrue("Expected non-HTTPS rejected", stats.rejectedNonHttps > 0)

        val devMatches = manager.findBestApisForIntent("github developer programming")
        assertTrue(devMatches.isNotEmpty())
        assertTrue(devMatches.all { it.https && it.authClass == ApiAuthClass.NONE_KEYLESS })

        val finMatches = manager.findBestApisForIntent("currency finance exchange rate")
        assertTrue(finMatches.isNotEmpty())

        val bookMatches = manager.findBestApisForIntent("books library reading")
        assertTrue(bookMatches.isNotEmpty())

        val sciMatches = manager.findBestApisForIntent("science space astronomy")
        assertTrue(sciMatches.isNotEmpty())

        val summary = manager.formatStatsSummary()
        assertTrue(summary.contains("API Intelligence Manager"))
    }

    @Test
    fun openApiParser_classifiesAuthAndRejectsInsecureOrDuplicateSpecs() = runBlocking {
        val keylessOpenApi3 = """
            {
              "openapi": "3.0.3",
              "info": { "title": "Maya Public Demo API", "version": "2.1.0" },
              "servers": [{ "url": "https://api.example-maya-demo.org/v2" }],
              "paths": {
                "/status": { "get": { "summary": "Health check", "operationId": "getStatus" } }
              }
            }
        """.trimIndent()
        val parsed = OpenApiSpecParser.parseJson(keylessOpenApi3).getOrThrow()
        assertEquals("Maya Public Demo API", parsed.title)
        assertEquals("2.1.0", parsed.version)
        assertTrue(parsed.isHttpsOnly)
        assertEquals(ApiAuthClass.NONE_KEYLESS, parsed.authClass)
        assertEquals(1, parsed.endpoints.size)

        val apiKeySpec = """
            {
              "openapi": "3.0.1",
              "info": { "title": "Keyed API", "version": "1.0.0" },
              "servers": [{ "url": "https://api.keyed-example.org" }],
              "components": { "securitySchemes": { "ApiKeyAuth": { "type": "apiKey", "in": "header", "name": "X-API-Key" } } },
              "paths": { "/data": { "get": { "summary": "Data" } } }
            }
        """.trimIndent()
        assertEquals(ApiAuthClass.API_KEY_REQUIRED, OpenApiSpecParser.parseJson(apiKeySpec).getOrThrow().authClass)

        val insecureSpec = """
            {
              "openapi": "3.0.0",
              "info": { "title": "Insecure API", "version": "1.0.0" },
              "servers": [{ "url": "http://insecure.example.org" }],
              "paths": {}
            }
        """.trimIndent()

        val manager = ApiIntelligenceManager(context)
        assertTrue(manager.registerOpenApiSpec(insecureSpec).isFailure)

        val reg1 = manager.registerOpenApiSpec(keylessOpenApi3)
        assertTrue(reg1.isSuccess)
        assertEquals(ApiLifecycleStatus.REGISTERED, reg1.getOrThrow().status)
        // Duplicate must be rejected
        assertTrue(manager.registerOpenApiSpec(keylessOpenApi3).isFailure)
    }

    @Test
    fun safeExecution_enforcesHttpsCachesResponsesAndHandlesRateLimitCooldown() = runBlocking {
        val prodManager = ApiIntelligenceManager(context, allowLocalTestHost = false)
        assertFalse(prodManager.executeSafeGet("http://example.org").success)
        assertFalse(prodManager.executeSafeGet("https://127.0.0.1:8080").success)
        assertFalse(prodManager.executeSafeGet("https://169.254.169.254/latest/meta-data").success)

        val okHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockServer = server
        val baseUrl = "http://127.0.0.1:${server.address.port}"

        server.createContext("/ok") { ex ->
            okHits.incrementAndGet()
            val body = """{"hello":"maya"}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/limited") { ex ->
            val body = """{"error":"too many requests"}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Retry-After", "60")
            ex.sendResponseHeaders(429, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        val testManager = ApiIntelligenceManager(context, allowLocalTestHost = true)
        val first = testManager.executeSafeGet("$baseUrl/ok")
        assertTrue(first.success)
        assertTrue(first.isJson)
        assertFalse(first.fromCache)

        val second = testManager.executeSafeGet("$baseUrl/ok")
        assertTrue(second.success)
        assertTrue(second.fromCache)
        assertEquals(1, okHits.get())

        val limited = testManager.executeSafeGet("$baseUrl/limited")
        assertFalse(limited.success)
        assertEquals(429, limited.httpCode)
        // Subsequent call during cooldown fails fast without hammering host
        val cooled = testManager.executeSafeGet("$baseUrl/ok", bypassCache = true)
        assertFalse(cooled.success)
        assertTrue(cooled.error.contains("cooldown"))
    }
}
