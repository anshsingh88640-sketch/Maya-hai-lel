package com.example.engines

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.example.ai.GeminiRestClient
import com.example.data.MayaSettingsData
import com.example.model.WhiteboardDrawCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale

data class StudyRevisionQuestion(
    val number: Int,
    val question: String,
    val expectedConcept: String,
    val hint: String
)

data class StudyLessonResult(
    val isSuccess: Boolean,
    val topicTitle: String,
    val spokenExplanation: String,
    val pageNotes: List<Pair<String, String>>,
    val whiteboardCommands: List<WhiteboardDrawCommand>,
    val revisionQuestions: List<StudyRevisionQuestion>,
    val errorMessage: String? = null
)

data class RevisionEvalResult(
    val isCorrect: Boolean,
    val feedbackHinglish: String
)

/**
 * 15-Photo Interactive Study Teacher & Voice Q&A Revision Engine (`StudyTeacherEngine`):
 * - Enforces a strict **1 to 15 photo limit**.
 * - Safely downscales each selected page/diagram photo to <= 1024px JPEG so even 15 high-res photos
 *   process cleanly with zero OOM risk.
 * - Sends all selected study photos together to Gemini Multimodal Vision to produce:
 *   1. Step-by-step simple, memorable Hinglish explanation covering every page/diagram.
 *   2. Structured Whiteboard drawing commands (diagrams, formulas, arrows, highlight boxes).
 *   3. 3 to 5 interactive Voice Q&A Revision Questions to verify Ansh understood & memorized the topic.
 */
class StudyTeacherEngine(
    private val context: Context,
    private val geminiRestClient: GeminiRestClient
) {
    companion object {
        private const val TAG = "StudyTeacherEngine"
        const val MAX_STUDY_PHOTOS = 15
        private const val MAX_IMAGE_SIDE_PX = 1024
        private const val JPEG_QUALITY = 76
    }

    suspend fun teachFromStudyPhotos(
        photoUris: List<Uri>,
        userQuestionHint: String,
        apiKey: String,
        preferredModel: String = MayaSettingsData.DEFAULT_GEMINI_REST_MODEL
    ): StudyLessonResult = withContext(Dispatchers.IO) {
        val cappedUris = photoUris.take(MAX_STUDY_PHOTOS)
        if (cappedUris.isEmpty()) {
            return@withContext StudyLessonResult(
                isSuccess = false,
                topicTitle = "",
                spokenExplanation = "",
                pageNotes = emptyList(),
                whiteboardCommands = emptyList(),
                revisionQuestions = emptyList(),
                errorMessage = "Please add 1 to 15 study photos first."
            )
        }

        val cleanedKey = apiKey.replace(Regex("\\s+"), "").trim()
        if (cleanedKey.isEmpty()) {
            return@withContext StudyLessonResult(
                isSuccess = false,
                topicTitle = "",
                spokenExplanation = "",
                pageNotes = emptyList(),
                whiteboardCommands = emptyList(),
                revisionQuestions = emptyList(),
                errorMessage = "Add your Gemini API key in Settings so Maya can read your study photos and teach you!"
            )
        }

        val compressedImages = mutableListOf<ByteArray>()
        for (uri in cappedUris) {
            decodeAndCompressUri(uri)?.let { compressedImages.add(it) }
        }
        if (compressedImages.isEmpty()) {
            return@withContext StudyLessonResult(
                isSuccess = false,
                topicTitle = "",
                spokenExplanation = "",
                pageNotes = emptyList(),
                whiteboardCommands = emptyList(),
                revisionQuestions = emptyList(),
                errorMessage = "Could not load selected study images. Try picking them again."
            )
        }

        val prompt = """
            Ansh has shared ${compressedImages.size} study page/diagram photo(s) to learn and memorize thoroughly.
            ${if (userQuestionHint.isNotBlank()) "Ansh's specific note/question: \"$userQuestionHint\"" else ""}

            TASK:
            1. Read EVERY page and diagram carefully and explain the entire topic step-by-step in simple, super-memorable Hinglish like an inspiring personal tutor (Maya).
            2. Generate clear Whiteboard diagram/formula commands summarizing the core concept visually (normalized coordinates xNorm, yNorm, widthNorm, heightNorm between 0.08 and 0.88; keep bottom 0.76..1.0 clear for notes).
            3. Create 3 to 5 interactive Hinglish revision questions to quiz Ansh right after explaining, verifying he understood and memorized the material!

            Return STRICT JSON ONLY:
            {
              "topicTitle": "Short clear topic title",
              "spokenExplanation": "Warm, clear, easy-to-remember step-by-step Hinglish explanation (4 to 7 crisp spoken sentences covering all pages & diagrams)",
              "pageNotes": [
                {"title": "Page 1 / Key Concept", "body": "Crisp memorable Hinglish summary & tricks to remember"}
              ],
              "commands": [
                {"type":"clear_board"},
                {"type":"draw_diagram","shape":"rect|circle|triangle|diamond|node","label":"Concept","xNorm":0.14,"yNorm":0.12,"widthNorm":0.30,"heightNorm":0.14,"colorHex":"#00E5FF"},
                {"type":"draw_arrow","fromX":0.44,"fromY":0.19,"toX":0.56,"toY":0.19,"label":"leads to","colorHex":"#7C4DFF"},
                {"type":"draw_formula","formulaText":"Key Formula / Rule","xNorm":0.50,"yNorm":0.46,"colorHex":"#00E676"},
                {"type":"highlight_box","xNorm":0.14,"yNorm":0.58,"widthNorm":0.72,"heightNorm":0.14,"label":"Exam Memory Trick","colorHex":"#FFB300"}
              ],
              "revisionQuestions": [
                {"question": "Short spoken Hinglish revision question 1?", "expectedConcept": "Core answer concept", "hint": "Short helpful hint"},
                {"question": "Short spoken Hinglish revision question 2?", "expectedConcept": "Core answer concept", "hint": "Short helpful hint"},
                {"question": "Short spoken Hinglish revision question 3?", "expectedConcept": "Core answer concept", "hint": "Short helpful hint"}
              ]
            }
        """.trimIndent()

        val rawRes = geminiRestClient.analyzeMultipleImagesMultimodal(
            apiKey = cleanedKey,
            jpegImages = compressedImages,
            prompt = prompt,
            systemInstruction = "You are Maya, Ansh's personal Hinglish AI Teacher. Make complex notes super simple, visual, and unforgettable, then test him warmly.",
            expectJson = true,
            preferredModel = preferredModel
        )

        val rawJson = rawRes.getOrElse { err ->
            return@withContext StudyLessonResult(
                isSuccess = false,
                topicTitle = "",
                spokenExplanation = "",
                pageNotes = emptyList(),
                whiteboardCommands = emptyList(),
                revisionQuestions = emptyList(),
                errorMessage = err.message ?: "Gemini Study Teacher failed."
            )
        }

        return@withContext runCatching {
            val trimmed = rawJson.substringAfter("{").substringBeforeLast("}").let { "{$it}" }
            val obj = JSONObject(trimmed)
            val topic = obj.optString("topicTitle", "Study Lesson (${compressedImages.size} Pages)").trim()
            val spoken = obj.optString("spokenExplanation").trim()
                .ifBlank { "Ansh, maine tumhare ${compressedImages.size} study pages samajh liye hain aur whiteboard par diagram bana diya hai!" }

            val notes = buildList {
                val arr = obj.optJSONArray("pageNotes")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val n = arr.optJSONObject(i) ?: continue
                        val t = n.optString("title", "Point ${i + 1}").trim()
                        val b = n.optString("body").trim()
                        if (b.isNotBlank()) add(t to b)
                    }
                }
            }

            val cmds = parseDrawCommands(obj.optJSONArray("commands"))
            val questions = buildList {
                val qArr = obj.optJSONArray("revisionQuestions")
                if (qArr != null) {
                    for (i in 0 until qArr.length().coerceAtMost(5)) {
                        val qObj = qArr.optJSONObject(i) ?: continue
                        val qText = qObj.optString("question").trim()
                        if (qText.isNotBlank()) {
                            add(
                                StudyRevisionQuestion(
                                    number = size + 1,
                                    question = qText,
                                    expectedConcept = qObj.optString("expectedConcept").trim(),
                                    hint = qObj.optString("hint").trim()
                                )
                            )
                        }
                    }
                }
            }.ifEmpty {
                listOf(
                    StudyRevisionQuestion(1, "Batao Ansh, is chapter ka sabse main concept kya tha?", topic, "Jo whiteboard pe highlight kiya hai"),
                    StudyRevisionQuestion(2, "Agar exam mein is par short note aaye toh pehla point kya likhoge?", topic, "Step 1 yaad karo"),
                    StudyRevisionQuestion(3, "Is topic ka key formula ya main example kya hai?", topic, "Green formula box dekho")
                )
            }

            StudyLessonResult(
                isSuccess = true,
                topicTitle = topic,
                spokenExplanation = spoken,
                pageNotes = notes,
                whiteboardCommands = cmds,
                revisionQuestions = questions
            )
        }.getOrElse { err ->
            Log.w(TAG, "Study JSON parse fallback: ${err.message}")
            StudyLessonResult(
                isSuccess = true,
                topicTitle = "Study Notes (${compressedImages.size} Pages)",
                spokenExplanation = rawJson.take(700),
                pageNotes = listOf("Study Summary" to rawJson.take(700)),
                whiteboardCommands = listOf(WhiteboardDrawCommand.ClearBoard()),
                revisionQuestions = listOf(
                    StudyRevisionQuestion(1, "Ansh, batao in notes ka sabse important point kya samajh aaya?", "Main idea", "First summary point"),
                    StudyRevisionQuestion(2, "Is concept ko apne words mein 1 line mein kaise samjhaoge?", "Definition", "Simple Hinglish mein bolo"),
                    StudyRevisionQuestion(3, "Exam ke liye kaunsa keyword ya formula yaad rakhna sabse zaroori hai?", "Key formula", "Highlight point")
                )
            )
        }
    }

    suspend fun evaluateRevisionAnswer(
        question: StudyRevisionQuestion,
        userAnswer: String,
        topicTitle: String,
        apiKey: String,
        preferredModel: String = MayaSettingsData.DEFAULT_GEMINI_REST_MODEL
    ): RevisionEvalResult = withContext(Dispatchers.IO) {
        val cleanedKey = apiKey.replace(Regex("\\s+"), "").trim()
        if (cleanedKey.isBlank()) {
            return@withContext RevisionEvalResult(
                isCorrect = userAnswer.length > 4,
                feedbackHinglish = "Badhiya koshish Ansh! Expected concept tha: ${question.expectedConcept}."
            )
        }

        val prompt = """
            Topic: "$topicTitle"
            Revision Question asked to Ansh: "${question.question}"
            Expected Core Concept: "${question.expectedConcept}"
            Ansh's Spoken/Typed Answer: "$userAnswer"

            Evaluate Ansh's answer warmly like Maya (encouraging Hinglish tutor).
            If mostly right, praise him genuinely! If wrong or partial, gently explain the right answer in 1-2 super easy Hinglish sentences so he memorizes it forever.
            Return STRICT JSON ONLY:
            {"isCorrect": true/false, "feedbackHinglish": "1-2 short warm spoken Hinglish sentences"}
        """.trimIndent()

        val res = geminiRestClient.generateText(
            apiKey = cleanedKey,
            prompt = prompt,
            expectJson = true,
            preferredModel = preferredModel
        )

        res.getOrNull()?.let { raw ->
            runCatching {
                val jsonStr = raw.substringAfter("{").substringBeforeLast("}").let { "{$it}" }
                val obj = JSONObject(jsonStr)
                val ok = obj.optBoolean("isCorrect", false)
                val fb = obj.optString("feedbackHinglish").trim()
                if (fb.isNotBlank()) return@withContext RevisionEvalResult(ok, fb)
            }
        }

        RevisionEvalResult(
            isCorrect = true,
            feedbackHinglish = "Nice try Ansh! Yaad rakhna: ${question.expectedConcept}."
        )
    }

    private fun decodeAndCompressUri(uri: Uri): ByteArray? {
        return runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, boundsOpts)
            }
            var sampleSize = 1
            val maxDim = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
            while (maxDim / sampleSize > MAX_IMAGE_SIDE_PX * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val rawBitmap = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return@runCatching null

            val scaled = scaleBitmapDown(rawBitmap, MAX_IMAGE_SIDE_PX)
            if (scaled !== rawBitmap) rawBitmap.recycle()

            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
            scaled.recycle()
            baos.toByteArray().takeIf { it.isNotEmpty() }
        }.onFailure { err ->
            Log.w(TAG, "Failed to decode study photo $uri: ${err.message}")
        }.getOrNull()
    }

    private fun scaleBitmapDown(src: Bitmap, maxSide: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxSide && h <= maxSide) return src
        val ratio = maxSide.toFloat() / maxOf(w, h).toFloat()
        val dstW = (w * ratio).toInt().coerceAtLeast(1)
        val dstH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, dstW, dstH, true)
    }

    private fun parseDrawCommands(arr: JSONArray?): List<WhiteboardDrawCommand> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                when (o.optString("type").lowercase(Locale.ROOT)) {
                    "clear_board" -> add(WhiteboardDrawCommand.ClearBoard())
                    "draw_diagram" -> add(
                        WhiteboardDrawCommand.DrawDiagram(
                            shape = o.optString("shape", "rect"),
                            label = o.optString("label"),
                            xNorm = o.optDouble("xNorm", 0.15).toFloat().coerceIn(0.05f, 0.85f),
                            yNorm = o.optDouble("yNorm", 0.14).toFloat().coerceIn(0.05f, 0.72f),
                            widthNorm = o.optDouble("widthNorm", 0.28).toFloat().coerceIn(0.10f, 0.75f),
                            heightNorm = o.optDouble("heightNorm", 0.14).toFloat().coerceIn(0.08f, 0.35f),
                            colorHex = o.optString("colorHex", "#00E5FF")
                        )
                    )
                    "draw_arrow" -> add(
                        WhiteboardDrawCommand.DrawArrow(
                            fromX = o.optDouble("fromX", 0.25).toFloat().coerceIn(0.05f, 0.95f),
                            fromY = o.optDouble("fromY", 0.20).toFloat().coerceIn(0.05f, 0.75f),
                            toX = o.optDouble("toX", 0.65).toFloat().coerceIn(0.05f, 0.95f),
                            toY = o.optDouble("toY", 0.20).toFloat().coerceIn(0.05f, 0.75f),
                            label = o.optString("label"),
                            colorHex = o.optString("colorHex", "#7C4DFF")
                        )
                    )
                    "draw_formula" -> add(
                        WhiteboardDrawCommand.DrawFormula(
                            formulaText = o.optString("formulaText"),
                            xNorm = o.optDouble("xNorm", 0.50).toFloat().coerceIn(0.10f, 0.90f),
                            yNorm = o.optDouble("yNorm", 0.46).toFloat().coerceIn(0.10f, 0.72f),
                            colorHex = o.optString("colorHex", "#00E676")
                        )
                    )
                    "highlight_box" -> add(
                        WhiteboardDrawCommand.HighlightBox(
                            xNorm = o.optDouble("xNorm", 0.14).toFloat().coerceIn(0.05f, 0.85f),
                            yNorm = o.optDouble("yNorm", 0.56).toFloat().coerceIn(0.05f, 0.72f),
                            widthNorm = o.optDouble("widthNorm", 0.72).toFloat().coerceIn(0.15f, 0.88f),
                            heightNorm = o.optDouble("heightNorm", 0.14).toFloat().coerceIn(0.08f, 0.32f),
                            label = o.optString("label"),
                            colorHex = o.optString("colorHex", "#FFB300")
                        )
                    )
                }
            }
        }
    }
}
