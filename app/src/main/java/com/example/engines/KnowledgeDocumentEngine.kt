package com.example.engines

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.ai.AiTaskProfile
import com.example.ai.ApiRouterManager
import com.example.ai.NaturalLanguageHumanizer
import com.example.ai.RouterRequest
import com.example.db.IndexedDocumentEntity
import com.example.db.MayaMemoryRepository
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

data class DocumentQaResult(
    val answer: String,
    val matchedDocTitles: List<String>,
    val usedCloudAi: Boolean
)

/**
 * Knowledge & Document Intelligence Engine (`KnowledgeDocumentEngine`).
 * - Extracts text from local PDFs via bundled `pdfbox-android` (zero-permission SAF URIs).
 * - Fetches public HTTPS articles safely (blocks loopback/private/link-local SSRF targets).
 * - Indexes documents locally in Room `documents_index` with extractive summaries & keywords.
 * - Answers Q&A using local chunk scoring + optional `ApiRouterManager` synthesis.
 */
class KnowledgeDocumentEngine(
    private val context: Context,
    private val memoryRepo: MayaMemoryRepository,
    private val apiRouter: ApiRouterManager
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    suspend fun indexPdfFromUri(uri: Uri): Result<IndexedDocumentEntity> = withContext(Dispatchers.IO) {
        DocsAndFilesEngine.ensureOfficeLibrariesInitialized(context)
        runCatching {
            val title = resolveDisplayName(uri).ifBlank { "Imported PDF" }
            val extracted = context.contentResolver.openInputStream(uri)?.use { input ->
                PDDocument.load(input).use { pdf ->
                    val stripper = PDFTextStripper()
                    stripper.endPage = minOf(pdf.numberOfPages, 40)
                    stripper.getText(pdf)
                }
            }.orEmpty()

            val cleaned = NaturalLanguageHumanizer.sanitizeExternalContent(extracted, maxChars = 40_000)
            if (cleaned.isBlank()) {
                throw IllegalStateException("No selectable text found in this PDF (it may be a scanned image PDF).")
            }
            val summary = summarizeLocally(cleaned)
            val keywords = extractKeywords(cleaned).joinToString(", ")
            val entity = IndexedDocumentEntity(
                title = title,
                sourceUri = uri.toString(),
                docType = "PDF",
                summary = summary,
                contentText = cleaned,
                keywords = keywords
            )
            val id = memoryRepo.saveIndexedDocument(entity)
            entity.copy(id = id)
        }
    }

    suspend fun indexPublicWebArticle(rawUrl: String): Result<IndexedDocumentEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = rawUrl.trim()
            val url = URL(trimmed)
            if (!url.protocol.equals("https", ignoreCase = true)) {
                throw IllegalArgumentException("Only HTTPS public article URLs are allowed.")
            }
            val host = url.host.orEmpty()
            if (host.isBlank() || isPrivateOrLocalHost(host)) {
                throw SecurityException("Blocked private or local network address.")
            }

            val req = Request.Builder()
                .url(trimmed)
                .header("User-Agent", "MayaAI-Reader/1.0")
                .build()
            val html = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("Article fetch failed (HTTP ${resp.code}).")
                resp.body?.string().orEmpty().take(250_000)
            }
            val titleMatch = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.getOrNull(1)
            val title = NaturalLanguageHumanizer.sanitizeExternalContent(titleMatch ?: host, 120)
                .ifBlank { host }
            val text = NaturalLanguageHumanizer.sanitizeExternalContent(html, maxChars = 30_000)
            if (text.length < 40) {
                throw IllegalStateException("Could not extract readable article text from that URL.")
            }
            val entity = IndexedDocumentEntity(
                title = title,
                sourceUri = trimmed,
                docType = "ARTICLE",
                summary = summarizeLocally(text),
                contentText = text,
                keywords = extractKeywords(text).joinToString(", ")
            )
            val id = memoryRepo.saveIndexedDocument(entity)
            entity.copy(id = id)
        }
    }

    suspend fun saveNoteToIndex(title: String, body: String): Result<IndexedDocumentEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val cleaned = NaturalLanguageHumanizer.sanitizeExternalContent(body, maxChars = 20_000)
            if (cleaned.isBlank()) throw IllegalArgumentException("Note content cannot be empty.")
            val entity = IndexedDocumentEntity(
                title = title.trim().ifBlank { "Saved Note" },
                sourceUri = "local://note",
                docType = "NOTE",
                summary = summarizeLocally(cleaned),
                contentText = cleaned,
                keywords = extractKeywords(cleaned).joinToString(", ")
            )
            val id = memoryRepo.saveIndexedDocument(entity)
            entity.copy(id = id)
        }
    }

    suspend fun answerQuestion(question: String): DocumentQaResult = withContext(Dispatchers.IO) {
        val q = question.trim()
        val docs = memoryRepo.getIndexedDocumentsSnapshot(60)
        if (docs.isEmpty()) {
            return@withContext DocumentQaResult(
                answer = "No documents indexed yet. Import a PDF, article URL, or note first.",
                matchedDocTitles = emptyList(),
                usedCloudAi = false
            )
        }

        val scoredChunks = mutableListOf<Pair<String, Pair<IndexedDocumentEntity, Double>>>()
        docs.forEach { doc ->
            chunkText(doc.contentText, 650).forEach { chunk ->
                val score = MayaMemoryRepository.cosineSimilarity(q, "${doc.title} ${doc.keywords} $chunk") +
                    if (chunk.contains(q, ignoreCase = true)) 0.3 else 0.0
                if (score > 0.04) {
                    scoredChunks.add(chunk to (doc to score))
                }
            }
        }
        val top = scoredChunks.sortedByDescending { it.second.second }.take(3)
        if (top.isEmpty()) {
            return@withContext DocumentQaResult(
                answer = "I couldn't find a strong match in your indexed docs for \"$q\". Try different keywords.",
                matchedDocTitles = emptyList(),
                usedCloudAi = false
            )
        }

        val titles = top.map { it.second.first.title }.distinct()
        val contextBlock = top.joinToString("\n\n---\n") { (chunk, meta) ->
            "Source: ${meta.first.title}\n$chunk"
        }

        if (apiRouter.hasAnyConfiguredProvider()) {
            val aiRes = apiRouter.route(
                RouterRequest(
                    systemInstruction = "Answer strictly using the provided document excerpts. Mention source titles and say clearly if something is not covered.",
                    prompt = "Question: $q\n\nExcerpts:\n$contextBlock",
                    taskProfile = AiTaskProfile.CODING_REASONING_STRUCTURED,
                    maxTokens = 450,
                    temperature = 0.25
                )
            )
            if (aiRes.isSuccess) {
                return@withContext DocumentQaResult(
                    answer = aiRes.getOrThrow().text,
                    matchedDocTitles = titles,
                    usedCloudAi = true
                )
            }
        }

        val offlineAnswer = "Top local match from ${titles.joinToString(", ")}:\n\n" +
            top.first().first.take(500)
        DocumentQaResult(
            answer = offlineAnswer,
            matchedDocTitles = titles,
            usedCloudAi = false
        )
    }

    private fun chunkText(text: String, maxChunkChars: Int): List<String> {
        val clean = text.trim()
        if (clean.length <= maxChunkChars) return listOf(clean)
        val chunks = mutableListOf<String>()
        var idx = 0
        while (idx < clean.length) {
            val end = minOf(idx + maxChunkChars, clean.length)
            chunks.add(clean.substring(idx, end))
            idx += (maxChunkChars - 100).coerceAtLeast(100)
        }
        return chunks
    }

    private fun summarizeLocally(text: String): String {
        val sentences = text.split(Regex("(?<=[.!?])\\s+"))
            .map { it.trim() }
            .filter { it.length >= 25 }
        return if (sentences.isNotEmpty()) {
            sentences.take(2).joinToString(" ").take(260)
        } else {
            text.take(260)
        }
    }

    private fun extractKeywords(text: String): List<String> {
        val stop = setOf("the", "and", "for", "with", "that", "this", "from", "are", "was", "have", "your", "will", "about", "into")
        return text.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 4 && it !in stop }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(8)
            .map { it.key }
    }

    private fun isPrivateOrLocalHost(host: String): Boolean {
        val lower = host.lowercase(Locale.ROOT)
        if (lower == "localhost" || lower.endsWith(".local")) return true
        return runCatching {
            val addrs = InetAddress.getAllByName(host)
            addrs.any { it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress || it.isAnyLocalAddress }
        }.getOrDefault(true)
    }

    private fun resolveDisplayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull().orEmpty()
}
