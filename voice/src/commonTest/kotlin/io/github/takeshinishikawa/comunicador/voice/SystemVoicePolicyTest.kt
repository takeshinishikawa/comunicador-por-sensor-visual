package io.github.takeshinishikawa.comunicador.voice

import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SystemVoicePolicyTest {
    private fun v(
        name: String,
        lang: String = "pt",
        country: String = "BR",
        network: Boolean = false,
        notInstalled: Boolean = false,
        quality: Int = 300,
        latency: Int = 300,
    ) = SystemVoiceInfo(name, lang, country, network, notInstalled, quality, latency)

    @Test
    fun picksOfflineBrazilianVoice() {
        val choice = SystemVoicePolicy.choose(listOf(v("pt-br-x-net", network = true), v("pt-br-x-local")))
        assertEquals("pt-br-x-local", assertIs<SystemVoiceChoice.Offline>(choice).voice.name)
    }

    @Test
    fun neverPicksNetworkVoice() {
        val choice = SystemVoicePolicy.choose(listOf(v("pt-br-x-net", network = true, quality = 500)))
        assertEquals(SystemVoiceChoice.OnlyNetworkOrNotInstalled, choice)
    }

    @Test
    fun skipsVoiceNotInstalled() {
        val choice = SystemVoicePolicy.choose(listOf(v("pt-br-x-a", notInstalled = true, quality = 500), v("pt-br-x-b", quality = 200)))
        assertEquals("pt-br-x-b", assertIs<SystemVoiceChoice.Offline>(choice).voice.name)
        assertEquals(
            SystemVoiceChoice.OnlyNetworkOrNotInstalled,
            SystemVoicePolicy.choose(listOf(v("pt-br-x-a", notInstalled = true))),
        )
    }

    @Test
    fun noPortugueseWhenOnlyOtherLanguagesOrPortugal() {
        assertEquals(SystemVoiceChoice.NoPortuguese, SystemVoicePolicy.choose(emptyList()))
        assertEquals(
            SystemVoiceChoice.NoPortuguese,
            SystemVoicePolicy.choose(listOf(v("en-us", lang = "en", country = "US"), v("pt-pt", country = "PT"))),
        )
    }

    @Test
    fun acceptsIso3CodesAndCase() {
        val choice = SystemVoicePolicy.choose(listOf(v("samsung", lang = "POR", country = "bra")))
        assertEquals("samsung", assertIs<SystemVoiceChoice.Offline>(choice).voice.name)
    }

    @Test
    fun brazilBeforeBarePortugueseThenQualityLatencyName() {
        val voices = listOf(
            v("pt-bare", country = "", quality = 500),
            v("br-low", quality = 200),
            v("br-high-slow", quality = 400, latency = 400),
            v("br-high-fast-b", quality = 400, latency = 200),
            v("br-high-fast-a", quality = 400, latency = 200),
        )
        assertEquals("br-high-fast-a", assertIs<SystemVoiceChoice.Offline>(SystemVoicePolicy.choose(voices)).voice.name)
        // Só pt sem país: aceita.
        val bare = SystemVoicePolicy.choose(listOf(v("pt-bare", country = "")))
        assertEquals("pt-bare", assertIs<SystemVoiceChoice.Offline>(bare).voice.name)
    }

    @Test
    fun neverPicksEngineAliasVoice() {
        // Google: "pt-BR-language" ordena antes de "pt-br-x-…" pelo nome; o motor decide se ela usa rede.
        val alias = SystemVoiceInfo("pt-BR-language", "pt", "BR", false, false, 400, 200, engineAlias = true)
        val local = v("pt-br-x-afs-local", quality = 400, latency = 200)
        assertEquals("pt-br-x-afs-local", assertIs<SystemVoiceChoice.Offline>(SystemVoicePolicy.choose(listOf(alias, local))).voice.name)
        assertEquals(SystemVoiceChoice.OnlyNetworkOrNotInstalled, SystemVoicePolicy.choose(listOf(alias)))
        assertFalse(SystemVoicePolicy.isUsable(alias))
    }

    @Test
    fun prefersVoiceWithoutNetworkFeaturesEvenWithLowerQuality() {
        val hybrid = SystemVoiceInfo("a-hybrid", "pt", "BR", false, false, 500, 100, networkCapable = true)
        val local = v("z-local", quality = 300)
        assertEquals("z-local", assertIs<SystemVoiceChoice.Offline>(SystemVoicePolicy.choose(listOf(hybrid, local))).voice.name)
        // Sozinha, ainda é aceita (não exige rede).
        assertEquals("a-hybrid", assertIs<SystemVoiceChoice.Offline>(SystemVoicePolicy.choose(listOf(hybrid))).voice.name)
    }

    @Test
    fun isUsableRejectsEveryUnsafeOrWrongVoice() {
        assertTrue(SystemVoicePolicy.isUsable(v("ok")))
        assertFalse(SystemVoicePolicy.isUsable(v("net", network = true)))
        assertFalse(SystemVoicePolicy.isUsable(v("missing", notInstalled = true)))
        assertFalse(SystemVoicePolicy.isUsable(v("pt-pt", country = "PT")))
        assertFalse(SystemVoicePolicy.isUsable(v("en", lang = "en", country = "US")))
    }

    @Test
    fun chainOrderPutsOfflineSystemVoiceFirst() {
        assertEquals(
            listOf(EngineKind.SYSTEM_TTS, EngineKind.EMBEDDED, EngineKind.TEXT_AND_BEEP),
            speechChainOrder(systemOffline = true, embeddedAvailable = true),
        )
        assertEquals(listOf(EngineKind.EMBEDDED, EngineKind.TEXT_AND_BEEP), speechChainOrder(false, true))
        assertEquals(listOf(EngineKind.SYSTEM_TTS, EngineKind.TEXT_AND_BEEP), speechChainOrder(true, false))
        assertEquals(listOf(EngineKind.TEXT_AND_BEEP), speechChainOrder(false, false))
    }

    @Test
    fun orderEnginesFollowsOrderAndSkipsMissing() {
        class E(override val kind: EngineKind) : SpeechEngine {
            override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult = SpeechResult.Completed(0, 0)
            override fun stop() = Unit
        }
        val embedded = E(EngineKind.EMBEDDED)
        val system = E(EngineKind.SYSTEM_TTS)
        val beep = E(EngineKind.TEXT_AND_BEEP)
        assertEquals(
            listOf(system, embedded, beep),
            orderEngines(speechChainOrder(true, true), listOf(embedded, system, beep)),
        )
        assertEquals(listOf(embedded, beep), orderEngines(speechChainOrder(false, true), listOf(embedded, system, beep)))
        assertEquals(listOf(beep), orderEngines(speechChainOrder(false, true), listOf(system, beep)))
    }
}
