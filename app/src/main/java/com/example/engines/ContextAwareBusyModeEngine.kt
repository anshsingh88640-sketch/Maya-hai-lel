package com.example.engines

import com.example.model.MayaPersona
import java.util.Locale

enum class IncomingIntent {
    AUTOMATED_OR_OTP,
    URGENT_REQUEST,
    BUSINESS_INQUIRY,
    DIRECT_QUESTION,
    GREETING,
    FOLLOW_UP,
    ORDINARY_CHAT
}

enum class MessagePriority { HIGH, MEDIUM, LOW }

data class ClassifiedMessage(
    val intent: IncomingIntent,
    val priority: MessagePriority,
    val shouldNotifyAnsh: Boolean,
    val reasonTag: String
)

/**
 * Part 9: Context-Aware Busy Mode Intent Classifier & Reply Verifier.
 *
 * Fixes the legacy generic-busy-reply bug:
 * - Understands message intent instead of replying "Ansh is busy" to every message.
 * - Never promises to call someone unless an explicit calling workflow exists.
 * - Preserves personality tone (Friend / Caring GF / Jarvis) while remaining natural.
 * - Verifies generated replies to block generic boilerplate and fake promises.
 */
object ContextAwareBusyModeEngine {

    private val urgentTerms = listOf(
        "urgent", "emergency", "accident", "hospital", "asap", "turant", "jaldi",
        "bahut zaroori", "zaroori", "help", "sos", "immediately", "abhi batao"
    )

    private val businessTerms = listOf(
        "collab", "collaboration", "sponsor", "sponsorship", "brand deal", "budget",
        "invoice", "payment", "client", "project", "proposal", "meeting", "rate",
        "pricing", "contract", "freelance", "campaign", "business"
    )

    private val greetingTerms = listOf(
        "hi", "hello", "hey", "namaste", "good morning", "good evening", "good night",
        "kaise ho", "kaisa hai", "kya haal", "gm", "gn", "yo", "sup"
    )

    private val questionHints = listOf(
        "?", "kya ", "kaise ", "kab ", "kaha ", "kahan ", "kyun ", "who ", "what ",
        "when ", "where ", "why ", "how ", "batao", "bhej", "milega", "send me"
    )

    private val followUpHints = listOf(
        "update", "reply", "seen", "check kiya", "hua kya", "status", "ready hai", "done?"
    )

    private val bannedPromisePhrases = listOf(
        "call you back shortly", "turant call karega", "will call you right away",
        "calling you in", "call karunga abhi", "i am an ai language model",
        "as an ai"
    )

    fun classify(sender: String, subject: String, text: String, isOtp: Boolean): ClassifiedMessage {
        if (isOtp) {
            return ClassifiedMessage(IncomingIntent.AUTOMATED_OR_OTP, MessagePriority.LOW, false, "OTP masked")
        }
        val combined = "$sender $subject $text".lowercase(Locale.ROOT).trim()
        val isFamilyOrBoss = sender.lowercase(Locale.ROOT).let {
            it.contains("mummy") || it.contains("mom") || it.contains("papa") || it.contains("dad") ||
                it.contains("boss") || it.contains("sir") || it.contains("ma'am")
        }

        val textLower = text.lowercase(Locale.ROOT).trim()
        val isGreetingOnly = textLower.length < 40 && greetingTerms.any { g ->
            textLower == g || textLower.startsWith("$g ") || textLower.endsWith(" $g") || textLower.contains(" $g ")
        } && !textLower.contains("?") && !textLower.contains("file") && !textLower.contains("link") && !textLower.contains("bhej")

        return when {
            urgentTerms.any { combined.contains(it) } -> ClassifiedMessage(
                IncomingIntent.URGENT_REQUEST,
                MessagePriority.HIGH,
                true,
                "Urgent message — Ansh alerted"
            )
            businessTerms.any { combined.contains(it) } -> ClassifiedMessage(
                IncomingIntent.BUSINESS_INQUIRY,
                MessagePriority.HIGH,
                true,
                "Business / collaboration inquiry"
            )
            isFamilyOrBoss && questionHints.any { combined.contains(it) } -> ClassifiedMessage(
                IncomingIntent.DIRECT_QUESTION,
                MessagePriority.HIGH,
                true,
                "Important question from $sender"
            )
            isGreetingOnly ->
                ClassifiedMessage(IncomingIntent.GREETING, MessagePriority.LOW, false, "Friendly greeting")
            questionHints.any { textLower.contains(it) } -> ClassifiedMessage(
                IncomingIntent.DIRECT_QUESTION,
                MessagePriority.MEDIUM,
                false,
                "Question — context reply"
            )
            followUpHints.any { textLower.contains(it) } -> ClassifiedMessage(
                IncomingIntent.FOLLOW_UP,
                MessagePriority.MEDIUM,
                true,
                "Follow-up message"
            )
            else -> ClassifiedMessage(IncomingIntent.ORDINARY_CHAT, MessagePriority.LOW, false, "Casual conversation")
        }
    }

    fun buildSystemInstruction(
        persona: MayaPersona,
        classified: ClassifiedMessage,
        busyContext: String
    ): String {
        val styleTone = when (persona) {
            MayaPersona.GF -> "warm, caring, polite Hinglish"
            MayaPersona.BIWI -> "affectionate, caring, natural Hinglish"
            MayaPersona.DOST -> "natural, friendly Hinglish like a smart real assistant"
        }
        return buildString {
            appendLine("You are Maya, Ansh Malik's context-aware assistant handling an incoming message while Ansh is focused ($busyContext).")
            appendLine("Detected intent: ${classified.intent.name} (priority: ${classified.priority.name}).")
            appendLine("Tone: $styleTone.")
            appendLine("STRICT RULES:")
            appendLine("1. Understand the actual message and respond helpfully to what the sender asked — do NOT send a generic 'Ansh is busy' template.")
            appendLine("2. Only mention Ansh is currently unavailable if the sender specifically needs Ansh's personal confirmation/decision.")
            appendLine("3. NEVER promise a phone call or specific callback time.")
            appendLine("4. Keep reply 1 to 2 natural sentences, zero quotes, zero markdown, zero 'As an AI' disclaimer.")
            if (classified.intent == IncomingIntent.BUSINESS_INQUIRY) {
                appendLine("5. Acknowledge the inquiry professionally, ask for brief details/budget/timeline if missing, and note you will pass the summary to Ansh.")
            }
        }
    }

    /**
     * Verifies LLM output so generic busy boilerplate or unverified call promises are never sent.
     */
    fun verifyOrRefineReply(
        candidate: String?,
        sender: String,
        incomingText: String,
        classified: ClassifiedMessage
    ): String {
        val cleaned = candidate?.trim()?.trim('"', '\'')?.replace(Regex("\\s+"), " ").orEmpty()
        val lower = cleaned.lowercase(Locale.ROOT)
        val hasBannedPromise = bannedPromisePhrases.any { lower.contains(it) }
        val isOnlyGenericBusy = lower.length < 55 &&
            (lower == "busy" || (lower.contains("abhi busy") && !lower.contains("note") && !lower.contains("details")))

        if (cleaned.isNotBlank() && !hasBannedPromise && !isOnlyGenericBusy) {
            return cleaned.take(260)
        }
        return buildContextualLocalFallback(sender, incomingText, classified)
    }

    fun buildContextualLocalFallback(
        sender: String,
        incomingText: String,
        classified: ClassifiedMessage
    ): String {
        val lowerText = incomingText.lowercase(Locale.ROOT)
        return when (classified.intent) {
            IncomingIntent.GREETING ->
                "Hey! Kaise ho? Message mil gaya — kya kaam tha, batao, main note kar leti hoon."
            IncomingIntent.BUSINESS_INQUIRY ->
                "Thanks for reaching out! Maine aapka business message note kar liya hai. Thodi details (scope/timeline) share kar dijiye, main Ansh ko summary de doongi."
            IncomingIntent.URGENT_REQUEST ->
                "Message urgently flag karke Ansh ko alert bhej diya hai. Please short me main point likh do taaki turant samajh aa jaye."
            IncomingIntent.DIRECT_QUESTION -> when {
                lowerText.contains("kaha") || lowerText.contains("where") ->
                    "Abhi exact location share nahi kar sakti, par maine message Ansh tak pahuncha diya hai."
                lowerText.contains("file") || lowerText.contains("link") || lowerText.contains("bhej") ->
                    "Samajh gayi, aapka request note kar liya hai — Ansh check karke share kar denge."
                else ->
                    "Aapka sawal note kar liya hai! Agar kuch extra context hai toh likh dijiye, main Ansh ko concise summary de doongi."
            }
            IncomingIntent.FOLLOW_UP ->
                "Update check kar rahi hoon — maine yeh follow-up highlight kar diya hai taaki Ansh ko turant dikh jaye."
            IncomingIntent.AUTOMATED_OR_OTP -> ""
            IncomingIntent.ORDINARY_CHAT ->
                "Haan ji, message mil gaya! Main note karke rakh rahi hoon, koi zaroori baat ho toh likh dena."
        }
    }
}
