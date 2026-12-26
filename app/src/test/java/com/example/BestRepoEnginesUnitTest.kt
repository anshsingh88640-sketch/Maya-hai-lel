package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.EmotionalState
import com.example.ai.MoodEngine
import com.example.ai.VaderSentimentEngine
import com.example.audio.NaturalSpeechCadence
import com.example.dev.LocalDevRuntimeEngine
import com.example.model.MayaMood
import com.example.model.MayaPersona
import com.example.repos.RepositoryHubManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BestRepoEnginesUnitTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        VaderSentimentEngine.resetForTest()
    }

    @Test
    fun vaderLexiconLoadsFromBundledAssets() {
        val size = VaderSentimentEngine.ensureLoaded(context)
        assertTrue("Expected bundled lexicon > 7000 entries, got $size", size > 7000)
        assertTrue(VaderSentimentEngine.lexiconSourceLabel().contains("vader_lexicon"))
    }

    @Test
    fun vaderScoresPositiveAndNegativeSentences() {
        VaderSentimentEngine.ensureLoaded(context)
        val positive = VaderSentimentEngine.analyze("I love this! Maya is amazing and super helpful.")
        assertTrue("Expected positive compound, got ${positive.compound}", positive.compound > 0.4f)
        val negative = VaderSentimentEngine.analyze("This is terrible and I hate it.")
        assertTrue("Expected negative compound, got ${negative.compound}", negative.compound < -0.4f)
        val hinglish = VaderSentimentEngine.analyze("Aaj bahut khush hoon, maza aaya")
        assertTrue("Expected Hinglish positive, got ${hinglish.compound}", hinglish.compound > 0.2f)
    }

    @Test
    fun moodEngineFusesVaderForNeutralEnglishInput() {
        VaderSentimentEngine.ensureLoaded(context)
        val reading = MoodEngine.analyzeEmpathy(
            transcript = "I am very happy and excited today",
            activePersona = MayaPersona.GF
        )
        assertTrue(reading.probableState in setOf(EmotionalState.EXCITEMENT, EmotionalState.AFFECTION))
        assertTrue(reading.confidence > 0f)

        val mummy = MoodEngine.analyzeEmpathy(
            transcript = "Mummy ne aaj tasty khana banaya",
            activePersona = MayaPersona.DOST
        )
        assertEquals(EmotionalState.AFFECTION, mummy.probableState)
    }

    @Test
    fun naturalSpeechCadenceSplitsPhrasesWithPauses() {
        val cues = NaturalSpeechCadence.plan(
            "Arre Ansh, tumne kya kamaal kiya! Kya tum ready ho? Chalo shuru karein.",
            "EXCITED"
        )
        assertTrue("Expected at least 3 cues, got ${cues.size}", cues.size >= 3)
        assertTrue(cues.first().pauseMsAfter > 0L)
        assertEquals(0L, cues.last().pauseMsAfter)
        cues.forEach { cue ->
            assertTrue(cue.rate in 0.80f..1.18f)
            assertTrue(cue.pitch in 0.88f..1.22f)
            assertTrue(cue.text.isNotBlank())
        }
    }

    @Test
    fun curatedReposIncludeVerifiedBestRepos() {
        val repos = RepositoryHubManager.initialCandidateRepos.map { it.fullName }
        listOf(
            "cjhutto/vaderSentiment",
            "k2-fsa/sherpa-onnx",
            "darkzOGx/youtube-automation-agent",
            "SWE-agent/mini-swe-agent",
            "cline/cline",
            "OpenHands/OpenHands"
        ).forEach { name -> assertTrue("Missing curated repo $name", repos.contains(name)) }
        assertNotNull(RepositoryHubManager.parseGitHubOwnerRepo("https://github.com/cjhutto/vaderSentiment"))
        assertFalse(repos.contains(""))
    }

    @Test
    fun termuxBuiltInSetupScriptInstallsCoreTools() {
        val script = LocalDevRuntimeEngine.TERMUX_SETUP_SCRIPT
        listOf("pkg update", "python", "nodejs-lts", "git", "gh", "ffmpeg").forEach { token ->
            assertTrue("Termux setup script missing $token", script.contains(token))
        }
        assertEquals("/data/data/com.termux/files/usr/bin", LocalDevRuntimeEngine.TERMUX_BIN_DIR)
    }
}
