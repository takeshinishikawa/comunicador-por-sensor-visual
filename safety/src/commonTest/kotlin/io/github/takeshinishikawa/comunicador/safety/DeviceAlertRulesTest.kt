package io.github.takeshinishikawa.comunicador.safety

import io.github.takeshinishikawa.comunicador.safety.AlertKind.BATTERY_CRITICAL
import io.github.takeshinishikawa.comunicador.safety.AlertKind.BATTERY_LOW
import io.github.takeshinishikawa.comunicador.safety.AlertKind.NO_VOICE
import io.github.takeshinishikawa.comunicador.safety.AlertKind.OVERHEATED
import io.github.takeshinishikawa.comunicador.safety.AlertKind.SILENT_BELL
import io.github.takeshinishikawa.comunicador.safety.AlertKind.SILENT_VOICE
import io.github.takeshinishikawa.comunicador.safety.AlertKind.UNPLUGGED
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceAlertRulesTest {
    private val rules = DeviceAlertRules()
    private val fine = DeviceReading(80, plugged = false, overheated = false, alarmMuted = false, totalSilence = false, voiceMuted = false)
    private val minute = 60_000L

    private fun shown(now: Long) = rules.shown(now)?.kind

    private fun sayable(now: Long, reading: DeviceReading): AlertKind? {
        rules.update(reading, now)
        return rules.toSay(now)
    }

    /** Lê, e fala o que houver para falar. */
    private fun sayAt(now: Long, reading: DeviceReading): AlertKind? {
        rules.update(reading, now)
        return rules.toSay(now)?.also { rules.said(it, now) }
    }

    @Test
    fun batteryLimitsAreInclusiveAndOnlyCountUnplugged() {
        assertNull(sayAt(0, fine.copy(batteryPercent = 21)))
        assertNull(sayAt(1, fine.copy(batteryPercent = 5, plugged = true)))
        assertNull(DeviceAlertRules().apply { update(DeviceReading(batteryPercent = 5), 0) }.shown(0), "tomada desconhecida")
        val fresh = DeviceAlertRules()
        fresh.update(fine.copy(batteryPercent = 20), 0)
        assertEquals(BATTERY_LOW, fresh.toSay(0))
        fresh.update(fine.copy(batteryPercent = 10), 0)
        assertEquals(BATTERY_CRITICAL, fresh.toSay(0))
    }

    @Test
    fun fallingToTenSpeaksRightAwayAndNeverGoesBackToLow() {
        assertEquals(BATTERY_LOW, sayAt(0, fine.copy(batteryPercent = 20)))
        assertNull(sayAt(minute, fine.copy(batteryPercent = 11)))
        assertEquals(BATTERY_CRITICAL, sayAt(2 * minute, fine.copy(batteryPercent = 10)))
        assertNull(sayAt(60 * minute, fine.copy(batteryPercent = 9)))
        val opened = DeviceAlertRules()
        opened.update(fine.copy(batteryPercent = 10), 0)
        opened.said(BATTERY_CRITICAL, 0)
        opened.update(fine.copy(batteryPercent = 11), 10 * minute)
        assertNull(opened.toSay(10 * minute))
    }

    @Test
    fun unpluggingWarnsButOpeningUnpluggedDoesNot() {
        assertNull(sayAt(0, fine))
        assertNull(shown(0))
        assertNull(sayAt(1, fine.copy(plugged = true)))
        assertEquals(UNPLUGGED, sayAt(2, fine))
        assertNull(sayAt(3, fine.copy(plugged = true)))
        assertNull(shown(3))
    }

    @Test
    fun aFailedReadingBetweenTwoGoodOnesHidesNothing() {
        rules.update(fine.copy(plugged = true), 0)
        rules.update(DeviceReading(), 1)
        rules.update(fine, 2)
        assertEquals(UNPLUGGED, shown(2))
        rules.dismiss(UNPLUGGED)
        rules.update(DeviceReading(), 3)
        rules.update(fine, 4)
        assertNull(shown(4), "voltou depois de dispensado")
    }

    @Test
    fun nothingKnownWarnsNothing() {
        assertNull(sayAt(0, DeviceReading()))
        assertNull(shown(0))
    }

    @Test
    fun aLooseCableSpeaksOnceEveryFiveMinutes() {
        var said = 0
        for (second in 0..12 * 60) if (sayAt(second * 1_000L, fine.copy(plugged = second % 4 < 2)) != null) said++
        assertEquals(3, said)
    }

    @Test
    fun whatLostItsReasonWhileWaitingIsNotSaid() {
        rules.update(fine.copy(overheated = true), 0)
        assertEquals(OVERHEATED, rules.toSay(0))
        rules.update(fine, 1)
        assertNull(rules.toSay(1))
    }

    @Test
    fun cutThreeTimesItGivesUpEvenIfTheReasonComesAndGoes() {
        val hot = fine.copy(overheated = true)
        for (round in 0..2) {
            val at = round * 30_000L
            assertEquals(OVERHEATED, sayable(at, hot))
            rules.update(fine, at + 1)
            rules.cut(OVERHEATED, at + 2) // a causa sumiu com a fala no meio
            assertNull(sayable(at + 20_001, hot))
        }
        assertNull(sayable(5 * minute, hot))
        rules.update(fine, 6 * minute)
        assertEquals(OVERHEATED, sayable(7 * minute, hot))
    }

    @Test
    fun aCutHoldsTheLessUrgentButNotTheMoreUrgent() {
        rules.update(fine.copy(plugged = true), 0)
        assertEquals(BATTERY_LOW, sayable(1, fine.copy(batteryPercent = 20)))
        rules.cut(BATTERY_LOW, 2)
        rules.dismiss(BATTERY_LOW)
        assertNull(rules.toSay(3), "o do carregador espera")
        assertEquals(UNPLUGGED, rules.toSay(20_002))
        assertEquals(BATTERY_CRITICAL, sayable(4, fine.copy(batteryPercent = 10)))
    }

    @Test
    fun theSilentBellThatComesBackSoonIsOnTopAgain() {
        rules.update(fine.copy(alarmMuted = true), 0)
        rules.dismiss(SILENT_BELL)
        rules.update(fine, 1)
        rules.update(fine.copy(alarmMuted = true), 2)
        assertTrue(rules.shown(2)!!.onTop)
    }

    @Test
    fun aFailedReadingRightAfterReturningDoesNotBringTheOldPlugBack() {
        rules.update(fine.copy(plugged = true), 0)
        rules.unwatched()
        rules.update(DeviceReading(), 1)
        rules.update(fine, 2)
        assertNull(shown(2))
    }

    @Test
    fun theFreshestIsOnTopForTwentySecondsThenOnlyWhenAllIsWell() {
        rules.update(fine.copy(batteryPercent = 15), 0)
        rules.update(fine.copy(batteryPercent = 15, alarmMuted = true, overheated = true), 5_000)
        assertEquals(OVERHEATED, shown(5_000))
        rules.update(fine.copy(batteryPercent = 9, alarmMuted = true, overheated = true), 10_000)
        assertEquals(BATTERY_CRITICAL, shown(10_000))
        assertTrue(rules.shown(29_999)!!.onTop)
        assertEquals(SILENT_BELL, shown(30_000))
        assertTrue(rules.shown(60 * minute)!!.onTop)
        rules.dismiss(SILENT_BELL)
        assertEquals(DeviceAlert(OVERHEATED, OVERHEATED.text, canRaiseVolume = false, onTop = false), rules.shown(30_000))
        rules.dismiss(OVERHEATED)
        assertEquals(BATTERY_CRITICAL, shown(30_000))
        rules.dismiss(BATTERY_CRITICAL)
        assertNull(shown(30_000), "bateria baixa atrás da quase no fim")
    }

    @Test
    fun dismissedComesBackWithANewReasonOrOnReopeningAndIsNotSaidAgain() {
        val hot = fine.copy(overheated = true)
        assertEquals(OVERHEATED, sayAt(0, hot))
        rules.dismiss(OVERHEATED)
        assertNull(shown(1))
        rules.update(fine, 2)
        rules.update(hot, 3)
        assertNull(shown(3), "voltou logo: é a mesma")
        rules.update(fine, 4)
        rules.update(hot, 4 + 5 * minute)
        assertTrue(rules.shown(4 + 5 * minute)!!.onTop)
        rules.dismiss(OVERHEATED)
        rules.said(OVERHEATED, 4 + 5 * minute)
        rules.reopened(60 * minute)
        assertTrue(rules.shown(60 * minute)!!.onTop)
        assertNull(rules.toSay(60 * minute))
    }

    @Test
    fun closedWithTheReasonBackItStaysClosed() {
        val hot = fine.copy(overheated = true)
        sayAt(0, hot)
        rules.update(fine, 1)
        rules.update(hot, 2)
        rules.dismiss(OVERHEATED)
        assertNull(sayAt(60 * minute, hot))
        assertNull(shown(60 * minute))
    }

    @Test
    fun whatEndedBeforeReopeningComesBackAsNewButIsNotSaidTooSoon() {
        val hot = fine.copy(overheated = true)
        sayAt(0, hot)
        rules.dismiss(OVERHEATED)
        rules.update(fine, 1)
        rules.reopened(2)
        assertNull(sayAt(30_000, hot))
        assertTrue(rules.shown(30_000)!!.onTop)
        assertEquals(OVERHEATED, sayAt(5 * minute, hot))
    }

    /** Sorteia liga/desliga, bateria, calor e Fechar. No fim a causa volta e fica, e ninguém mais fecha: nada pode calá-la. */
    @Test
    fun noSequenceSilencesAReasonThatStays() {
        val step = 2_000L
        for (seed in 0 until 300) {
            val random = Random(seed)
            val rules = DeviceAlertRules()
            val said = HashMap<AlertKind, MutableList<Long>>()
            val onTop = HashMap<AlertKind, MutableList<Long>>()
            var reading = fine.copy(plugged = true)
            var now = 0L
            fun tick() {
                now += step
                rules.update(reading, now)
                rules.toSay(now)?.let {
                    rules.said(it, now)
                    said.getOrPut(it) { mutableListOf() } += now
                }
                rules.shown(now)?.takeIf { it.onTop }?.let { onTop.getOrPut(it.kind) { mutableListOf() } += now }
            }
            val pace = random.nextInt(3, 60) // de cabo que oscila a cada poucos segundos a trocas de minuto em minuto
            repeat(random.nextInt(600)) {
                if (random.nextInt(pace) == 0) reading = reading.copy(plugged = random.nextBoolean())
                if (random.nextInt(pace) == 0) reading = reading.copy(batteryPercent = listOf(80, 20, 10).random(random))
                if (random.nextInt(pace) == 0) reading = reading.copy(overheated = random.nextBoolean())
                if (random.nextInt(pace) == 0) rules.shown(now)?.let { rules.dismiss(it.kind) }
                tick()
            }
            reading = fine.copy(plugged = true)
            tick()
            val back = now
            val percent = listOf(80, 20, 10).random(random)
            reading = fine.copy(batteryPercent = percent, overheated = random.nextBoolean())
            while (now < back + 5 * minute + 30_000) tick()
            val lasting = listOfNotNull(
                OVERHEATED.takeIf { reading.overheated == true }, BATTERY_CRITICAL.takeIf { percent == 10 }, BATTERY_LOW.takeIf { percent == 20 }, UNPLUGGED,
            )
            assertEquals(lasting.first(), rules.shown(now)?.kind, "semente $seed")
            for (kind in lasting) assertTrue(said[kind].orEmpty().any { it > back }, "semente $seed: $kind calado")
            said.forEach { (kind, at) -> at.zipWithNext { a, b -> assertTrue(b - a >= 5 * minute, "semente $seed: $kind falado em $a e $b") } }
            onTop.forEach { (kind, at) ->
                for (from in at) assertTrue(at.count { it in from until from + 5 * minute } * step <= 20_000, "semente $seed: $kind por cima demais desde $from")
            }
        }
    }

    @Test
    fun theSilentBellIsOnlyShownAndSaysWhatToDoWhenRaisingFails() {
        val muted = fine.copy(alarmMuted = true)
        rules.update(muted, 0)
        assertNull(rules.toSay(0))
        assertEquals(DeviceAlert(SILENT_BELL, SILENT_BELL.text, canRaiseVolume = true, onTop = true), rules.shown(0))
        rules.update(muted, 1, afterRaise = true)
        rules.update(muted, 2)
        assertTrue("Não Perturbe" in rules.shown(2)!!.text)
        assertTrue(rules.shown(2)!!.canRaiseVolume)
        rules.update(muted.copy(totalSilence = true), 3)
        assertFalse(rules.shown(3)!!.canRaiseVolume)
        rules.update(fine.copy(alarmMuted = false), 4, afterRaise = true)
        assertNull(shown(4))
        rules.update(muted, 5)
        assertEquals(SILENT_BELL.text, rules.shown(5)!!.text)
    }

    @Test
    fun theSilentVoiceCallsOnceUnlessTheAlarmIsSilentToo() {
        val muted = fine.copy(voiceMuted = true)
        assertNull(sayable(0, muted.copy(alarmMuted = true)))
        assertNull(sayable(1, muted.copy(totalSilence = true)))
        assertEquals("Campainha sem som. Desligue o Não Perturbe do celular.", rules.shown(1)!!.text)
        assertEquals(SILENT_VOICE, sayAt(2, muted))
        assertEquals(DeviceAlert(SILENT_VOICE, SILENT_VOICE.text, canRaiseVolume = true, onTop = true), rules.shown(2))
        assertNull(sayable(60 * minute, muted))
        rules.reopened(61 * minute)
        assertNull(sayable(61 * minute, muted))
    }

    /** Fechada a da campainha, a voz que emudece depois é outro aviso; o texto diz os dois, porque o toque aumenta os dois. */
    @Test
    fun theVoiceThatGoesSilentAfterTheBellWasClosedIsANewAlert() {
        rules.update(fine.copy(alarmMuted = true), 0)
        rules.dismiss(SILENT_BELL)
        rules.update(fine.copy(alarmMuted = true, voiceMuted = true), 1)
        assertEquals("Campainha e voz sem som. Toque aqui para aumentar o volume.", rules.shown(1)!!.text)
        rules.dismiss(rules.shown(1)!!.kind)
        assertNull(shown(2))
    }

    @Test
    fun whenOnlyTheVoiceStaysSilentAfterRaisingItSaysSo() {
        rules.update(fine.copy(alarmMuted = true, voiceMuted = true), 0)
        rules.update(fine.copy(voiceMuted = true), 1, afterRaise = true)
        assertEquals("Ainda sem som. Desligue o Não Perturbe ou aumente a mídia nos ajustes.", rules.shown(1)!!.text)
        rules.update(fine, 2)
        rules.update(fine.copy(voiceMuted = true), 3)
        assertEquals(SILENT_VOICE.text, rules.shown(3)!!.text)
    }

    @Test
    fun theMissingVoiceStaysOnTopUntilSolvedOrClosedAndNoVolumeFixesIt() {
        val missing = fine.copy(voice = VoiceHealth.MISSING)
        assertEquals(NO_VOICE, sayAt(0, missing))
        val strip = DeviceAlert(NO_VOICE, NO_VOICE.text, canRaiseVolume = false, onTop = true)
        rules.update(missing, 60 * minute, afterRaise = true)
        assertEquals(strip, rules.shown(60 * minute))
        assertNull(rules.toSay(60 * minute), "um som por ocorrência")
        rules.update(fine, 61 * minute) // leitura sem notícia da voz
        assertEquals(strip, rules.shown(61 * minute))
        rules.update(fine.copy(voice = VoiceHealth.NOT_ANSWERING), 62 * minute)
        assertEquals("A voz do celular não respondeu. Toque aqui para resolver.", rules.shown(62 * minute)?.text)
        rules.dismiss(NO_VOICE)
        rules.update(missing, 63 * minute)
        assertNull(shown(63 * minute), "fechada, segue a mesma")
        rules.update(fine.copy(voice = VoiceHealth.READY), 64 * minute)
        assertNull(shown(64 * minute))
        assertEquals(NO_VOICE, sayAt(70 * minute, missing))
        assertEquals(NO_VOICE, shown(70 * minute))
    }

    /** Uma faixa por vez, na ordem, e o som de cada uma só quando é ela que está à mostra. */
    @Test
    fun theBellWithoutSoundComesFirstThenTheMissingVoiceThenTheSilentOne() {
        val all = fine.copy(alarmMuted = true, voiceMuted = true, voice = VoiceHealth.MISSING)
        assertNull(sayAt(0, all.copy(totalSilence = true)))
        assertEquals("Campainha sem som. Desligue o Não Perturbe do celular.", rules.shown(0)?.text)
        rules.update(all, 1)
        assertEquals("Campainha e voz sem som. Toque aqui para aumentar o volume.", rules.shown(1)?.text)
        assertEquals(NO_VOICE, sayAt(2, fine.copy(voiceMuted = true, voice = VoiceHealth.MISSING)))
        assertEquals(NO_VOICE, shown(2))
        assertNull(rules.toSay(3))
        rules.dismiss(NO_VOICE)
        assertEquals(SILENT_VOICE, shown(4))
        assertEquals(SILENT_VOICE, rules.toSay(4))
    }
}
