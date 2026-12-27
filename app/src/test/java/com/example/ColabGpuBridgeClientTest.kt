package com.example

import com.example.cloud.ColabBridgeStatus
import com.example.cloud.ColabFallbackDecision
import com.example.cloud.ColabGpuBridgeClient
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ColabGpuBridgeClientTest {

    private var mockServer: HttpServer? = null

    @After
    fun tearDown() {
        mockServer?.stop(0)
        mockServer = null
    }

    @Test
    fun permanentConfigUrl_isExactAndContainsNoTemporaryCloudflareUrl() {
        assertEquals(
            "https://raw.githubusercontent.com/anshsingh88640-sketch/Maya-hai-lel/main/server.json",
            ColabGpuBridgeClient.SERVER_CONFIG_URL
        )
        assertFalse(ColabGpuBridgeClient.SERVER_CONFIG_URL.contains("trycloudflare"))
        assertEquals(
            "Google Colab abhi kaam nahi kar raha hai. Chhod doon, ya GitHub Actions (CPU mode) par try karoon?",
            ColabGpuBridgeClient.COLAB_UNAVAILABLE_PROMPT
        )
    }

    @Test
    fun healthCheck_marksReadyWithoutAutoGenerating_andGenerateVideoPostsToExpectedEndpoint() = runBlocking {
        val generateCalls = AtomicInteger(0)
        var capturedPayload: JSONObject? = null

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockServer = server
        val baseUrl = "http://127.0.0.1:${server.address.port}"

        server.createContext("/server.json") { ex ->
            val body = """{"colab_url":"$baseUrl"}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/health") { ex ->
            val body = """{"status":"READY","gpu":{"name":"Tesla T4"}}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/generate-video") { ex ->
            generateCalls.incrementAndGet()
            capturedPayload = JSONObject(ex.requestBody.readBytes().toString(StandardCharsets.UTF_8))
            val body = """{"job_id":"colab_77","status":"QUEUED"}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        val alerts = mutableListOf<String>()
        val bridge = ColabGpuBridgeClient(
            configUrl = "$baseUrl/server.json",
            allowLocalTestHost = true,
            onNotifyUser = { alerts.add(it) }
        )

        val state = bridge.refreshHealth()
        assertEquals(ColabBridgeStatus.READY, state.status)
        assertTrue(state.isReady)
        assertEquals("Tesla T4", state.gpuInfo)
        assertEquals(0, generateCalls.get())
        assertTrue(alerts.isEmpty())

        val taskRes = bridge.generateVideo(
            taskType = "voice_cloning",
            promptOrScript = "Namaste dosto, aaj hum dekhenge...",
            options = JSONObject().put("aspect_ratio", "9:16")
        )
        assertTrue(taskRes.success)
        assertEquals(1, generateCalls.get())
        assertEquals("voice_cloning", capturedPayload?.optString("task_type"))
        assertEquals(false, capturedPayload?.optBoolean("auto_upload", true))
    }

    @Test
    fun emptyConfigOrFailedHealth_speaksExactFallbackPromptAndParsesVerbalChoice() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockServer = server
        val baseUrl = "http://127.0.0.1:${server.address.port}"

        server.createContext("/empty.json") { ex ->
            val body = """{"colab_url":""}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        val spoken = mutableListOf<String>()
        val bridge = ColabGpuBridgeClient(
            configUrl = "$baseUrl/empty.json",
            allowLocalTestHost = true,
            onNotifyUser = { spoken.add(it) }
        )

        val state = bridge.refreshHealth()
        assertEquals(ColabBridgeStatus.UNAVAILABLE, state.status)
        assertTrue(state.awaitingFallbackDecision)
        assertEquals(1, spoken.size)
        assertEquals(ColabGpuBridgeClient.COLAB_UNAVAILABLE_PROMPT, spoken[0])

        assertEquals(
            ColabFallbackDecision.GITHUB_ACTIONS_CPU,
            bridge.handleVerbalFallbackChoice("GitHub Actions CPU mode par try karo")
        )
        assertFalse(bridge.state.value.awaitingFallbackDecision)

        assertEquals(
            ColabFallbackDecision.SKIPPED,
            bridge.handleVerbalFallbackChoice("abhi chhod do")
        )
    }
}
