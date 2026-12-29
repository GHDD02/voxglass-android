package com.voxglass.app

import com.voxglass.app.engine.AsrEvent
import com.voxglass.app.engine.AsrJsonParser
import com.voxglass.app.engine.GateStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AsrEventParserTest {

    @Test
    fun parsesCommitPartialReplaceAndEouEvents() {
        val raw = """
            [
              {"type":"commit","words":[{"text":"Привет,","start":0.10,"end":0.45},{"text":"мир","start":0.46,"end":0.80}]},
              {"type":"partial","open":[{"text":"как","start":1.00,"end":1.20}],"tail":[{"text":"дела","start":1.21,"end":1.50}]},
              {"type":"replace","words":[{"text":"Привет,","start":0.10,"end":0.45},{"text":"\n\n","start":0.45,"end":0.46,"join":true}]},
              {"type":"eou","at":1.50,"p":0.942}
            ]
        """.trimIndent()

        val events = AsrJsonParser.parseEvents(raw)
        assertEquals(4, events.size)
        val commit = events[0] as AsrEvent.Commit
        assertEquals("Привет,", commit.words[0].text)
        assertEquals(0.45f, commit.words[0].end, 1e-4f)

        val partial = events[1] as AsrEvent.Partial
        assertEquals("как", partial.open.single().text)
        assertEquals("дела", partial.tail.single().text)

        val replace = events[2] as AsrEvent.Replace
        assertTrue(replace.words[1].join)
        assertEquals("\n\n", replace.words[1].text)

        val eou = events[3] as AsrEvent.Eou
        assertEquals(0.942f, eou.probability, 1e-4f)
    }

    @Test
    fun parsesLanguageGateJson() {
        val ok = AsrJsonParser.parseGate(
            """{"status":"OK","lang":"ru","pRu":0.9612,"pEn":0.0211,"topLang":"ru","topProb":0.9612,"speechSec":5.210}"""
        )
        assertEquals(GateStatus.OK, ok.status)
        assertEquals("ru", ok.lang)
        assertEquals(5.210f, ok.speechSec, 1e-3f)

        val rejected = AsrJsonParser.parseGate(
            """{"status":"UNSUPPORTED_LANGUAGE","lang":"","pRu":0.04,"pEn":0.02,"topLang":"fr","topProb":0.88,"speechSec":3.4}"""
        )
        assertEquals(GateStatus.UNSUPPORTED_LANGUAGE, rejected.status)
        assertEquals("fr", rejected.topLang)
        assertEquals("", rejected.lang)
        val waiting = AsrJsonParser.parseGate(
            """{"status":"NEED_MORE_SPEECH","lang":"","pRu":0.398,"pEn":0.003,"topLang":"ru","topProb":0.398,"speechSec":0.680}"""
        )
        assertEquals(GateStatus.NEED_MORE_SPEECH, waiting.status)
        assertEquals("ru", waiting.topLang)
        assertEquals(0.680f, waiting.speechSec, 1e-3f)
    }
}
