package io.github.ttabouch12.dilmac

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PipelineTest {
    @Test
    fun subtitleHallucinationsAreDropped() {
        assertEquals("", Hallucinations.clean("Altyazı M.K."))
        assertEquals("", Hallucinations.clean(" Thank you for watching! "))
        assertEquals("", Hallucinations.clean("..."))
        assertEquals("Kadıköy'e gidiyor mu?", Hallucinations.clean("Kadıköy'e gidiyor mu?"))
    }

    @Test
    fun wavHeaderMatchesData() {
        val wav = Wav.encode(FloatArray(1600) { 0.5f })
        assertEquals(44 + 3200, wav.size)
        assertEquals("RIFF", String(wav.copyOfRange(0, 4)))
        assertEquals("WAVE", String(wav.copyOfRange(8, 12)))
        val dataLen = (wav[40].toInt() and 0xff) or ((wav[41].toInt() and 0xff) shl 8)
        assertEquals(3200, dataLen)
    }

    @Test
    fun whisperLanguageNamesBecomeCodes() {
        assertEquals("tr", Engines.languageCode("turkish"))
        assertEquals("en", Engines.languageCode("English"))
        assertEquals("tr", Engines.languageCode("tr"))
    }

    @Test
    fun settingsSurviveSaving() {
        val s = AppSettings(asr = AsrChoice.GEMINI, mt = MtChoice.MLKIT, farGateDb = -35f, maxPeople = 3,
            whoIsMe = WhoIsMe.VOICE, groqKey = "k", voiceForMe = "en-us-x-iom-local")
        val back = AppSettings.fromJson(s.toJson())
        assertEquals(s, back)
        assertTrue(AppSettings.fromJson("not json") == AppSettings())
    }

    @Test
    fun savedSettingsDropRetiredModelAndKeySpaces() {
        val s = AppSettings.fromJson("""{"groqKey":" gsk_abc\n","geminiKey":"AIza ","groqLlmModel":"llama-3.3-70b-versatile"}""")
        assertEquals("gsk_abc", s.groqKey)
        assertEquals("AIza", s.geminiKey)
        assertEquals("openai/gpt-oss-120b", s.groqLlmModel)
    }
}
