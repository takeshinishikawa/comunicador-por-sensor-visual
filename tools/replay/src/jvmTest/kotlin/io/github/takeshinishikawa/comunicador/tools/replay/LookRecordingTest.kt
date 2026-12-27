package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.gaze.LookPrompt
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol.PauseReason
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol.Step
import io.github.takeshinishikawa.comunicador.lab.recording.LookEvent
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecording
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecordingFormat
import io.github.takeshinishikawa.comunicador.lab.recording.RecordedPoints
import io.github.takeshinishikawa.comunicador.lab.recording.lookSummaryLines
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Gravador de verdade → bytes do zip → leitor de verdade → o mesmo roteiro, com o mesmo resultado. Só dados sintéticos. */
class LookRecordingTest {
    private fun bytes(r: LookRecording) = ByteArrayOutputStream().also { LookRecordingFormat.write(r, it) }.toByteArray()
    private fun read(b: ByteArray, max: Long = LookRecordingReader.MAX_TEXT_BYTES) = LookRecordingReader.read(ByteArrayInputStream(b), max)
    private fun text(b: ByteArray) = ZipInputStream(ByteArrayInputStream(b)).let { it.nextEntry; it.readBytes().decodeToString() }
    private fun zip(text: String, name: String = LookRecordingFormat.ENTRY) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { it.putNextEntry(ZipEntry(name)); it.write(text.toByteArray()) }
    }.toByteArray()

    private fun temp(name: String, content: ByteArray? = null) =
        File.createTempFile("sintetico-", name).apply { deleteOnExit(); content?.let(::writeBytes) }

    private fun FaceFeatures.asRecorded() = FaceFeatures.noFace(tsNanos).copy(
        facePresent = facePresent, irisLeftX = irisLeftX, irisLeftY = irisLeftY, irisRightX = irisRightX, irisRightY = irisRightY,
        openLeft = openLeft, openRight = openRight, hasBlendshapes = hasBlendshapes, eyeBlinkLeft = eyeBlinkLeft, eyeBlinkRight = eyeBlinkRight,
        headYaw = headYaw, headPitch = headPitch, headRoll = headRoll, headZ = headZ, faceX = faceX, faceY = faceY,
        irisDiameterPx = irisDiameterPx, qualityFlags = qualityFlags,
    )

    private fun assertSame(a: RecordedPoints?, b: RecordedPoints?) {
        assertEquals(a == null, b == null)
        if (a == null || b == null) return
        assertEquals(listOf(a.tsNanos, a.facePresent, a.imageWidth, a.imageHeight, a.rotationDegrees), listOf(b.tsNanos, b.facePresent, b.imageWidth, b.imageHeight, b.rotationDegrees))
        assertContentEquals(a.points.map { it.toRawBits() }, b.points.map { it.toRawBits() })
        assertContentEquals(a.matrix.map { it.toRawBits() }, b.matrix.map { it.toRawBits() })
    }

    /** O arquivo tem todo quadro que saiu da câmera, e refazê-lo dá o mesmo resultado. */
    private fun assertReplays(p: LookPerson): LookReplay {
        val back = read(bytes(p.recording))
        assertFalse(back.truncated)
        val frames = back.events.mapNotNull { e ->
            when (e) {
                is LookEvent.Frame -> e.points to e.features
                is LookEvent.Undelivered -> e.points to null
                else -> null
            }
        }
        assertEquals(p.sent.size, frames.size)
        p.sent.zip(frames).forEach { (sent, got) ->
            assertSame(sent.first, got.first)
            assertEquals(sent.second?.asRecorded(), got.second)
        }
        val replay = LookReplay(back)
        replay.run()
        assertEquals(p.result, replay.result)
        assertEquals(lookSummaryLines(p.result), back.summary)
        assertEquals(0, replay.divergences)
        val out = StringBuilder()
        assertEquals(0, runCli(arrayOf("olhar", temp(".zip", bytes(p.recording)).path), out, out), "$out")
        assertTrue("BATE:" in out && "NÃO BATE" !in out)
        return replay
    }

    private fun LookReplay.total(u: FrameUse) = uses.values.sumOf { it[u.ordinal] }

    @Test
    fun aWholeRunComesBackEqual() {
        val p = LookPerson().finish()
        val look = assertNotNull(p.result.look)
        assertTrue(look.head.measured && look.stillToMoved != null, "$look")
        assertEquals(24, p.result.eightWay?.measured)
        val replay = assertReplays(p)
        assertEquals(p.sent.size, replay.uses.values.sumOf { it.sum() })
        assertTrue(replay.total(FrameUse.ACCEPTED) > 1_500, "${replay.total(FrameUse.ACCEPTED)}")
        assertEquals(0, replay.total(FrameUse.UNDELIVERED))
        // As contas novas precisam da posição da câmera em relação aos alvos.
        assertEquals(LookEvent.Place(0, 0, 97, 1080, 2340), read(bytes(p.recording)).events.filterIsInstance<LookEvent.Place>().single().copy(t = 0))
    }

    /** O roteiro lê o relógio várias vezes numa chamada; o arquivo só tem um valor. Com leituras 3 ms distantes, um relógio solto não bateria. */
    @Test
    fun theClockStandsStillDuringEachCall() {
        for (seed in 5L..8L) assertReplays(LookPerson(seed, readNanos = 3_000_000L).finish())
    }

    /** O teste gravado é o mesmo teste: gravar não muda tempo, alvo nem resultado. */
    @Test
    fun recordingDoesNotChangeTheTest() {
        val plain = LookPerson(record = false).finish()
        assertNull(plain.recorder.recording)
        val recorded = LookPerson().finish()
        assertEquals(plain.prompts, recorded.prompts)
        assertEquals(plain.result, recorded.result)
    }

    @Test
    fun everyIncidentComesBackEqual() {
        val incidents = linkedMapOf<String, LookPerson.() -> Unit>(
            "pausa" to {
                once("p", step == Step.STILL && recorder.progress > 0.2f) { recorder.pause(PauseReason.USER) }
                once("c", step == Step.PAUSED) { recorder.resume() }
            },
            "giro" to {
                once("g", step == Step.MOVED) { recorder.onRotation(90); recorder.setScreen(PHONE.copy(widthPx = 2200, heightPx = 1080)) }
                once("v", prompts.last() == LookPrompt.INTERRUPTED && step == Step.WAIT_READY && recorder.pauseReason == null && LookPrompt.INTERRUPTED in prompts) {
                    recorder.setScreen(PHONE); recorder.onRotation(0)
                }
            },
            "toque" to {
                once("d", step == Step.HAND) { recorder.onTouchDown(); recorder.onTouch() } // com a mão: não pausa
                once("a", step == Step.RETURN) { recorder.onTouchDown() } // o dedo esquecido
                once("b", step == Step.MOVED) { recorder.onTouch() }
                once("e", step == Step.ARROWS) { recorder.onTouchDown(); recorder.onTouch() }
                once("f", step == Step.PAUSED) { recorder.resume() }
            },
            "fala inaudível" to {
                once("m", step == Step.STILL_INTRO) { audible = false }
                once("n", step == Step.PAUSED) { audible = true; recorder.resume() }
            },
            "câmera parada" to {
                once("o", step == Step.ARROWS) { cameraOn = false }
                once("q", step == Step.PAUSED) { cameraOn = true; recorder.resume() }
            },
            "rosto perdido" to { visible = !(step == Step.STILL && seconds % 5 < 2) },
            "olho fechado" to { eyes = if (step in setOf(Step.STILL, Step.HAND) && seconds % 4 < 0.4) 0.02f else 0.3f },
            "não entregues" to { dropNext = (seconds * 30).toInt() % 7 < 2 },
            "sem pontos no começo" to { pointsOn = step != Step.PREPARATION },
            "encerrar antes" to {
                once("x", step == Step.HAND) { recorder.pause(PauseReason.USER) }
                once("y", step == Step.PAUSED) { recorder.endEarly() }
            },
            "calibração falha" to { visible = step != Step.CALIBRATION || recorder.progress < 0.05f },
        )
        val replays = incidents.mapValues { (name, incident) ->
            val p = LookPerson(incident = incident).finish()
            try {
                p to assertReplays(p)
            } catch (e: AssertionError) {
                throw AssertionError(name, e)
            }
        }
        fun of(name: String) = replays.getValue(name)
        // Cada incidente aconteceu de fato.
        for (name in listOf("pausa", "fala inaudível", "câmera parada", "encerrar antes")) assertEquals(1, of(name).first.result.pauses, name)
        assertEquals(1, of("giro").first.result.interruptions)
        assertEquals(1, of("toque").first.result.pauses)
        assertTrue(of("encerrar antes").first.result.endedEarly)
        of("calibração falha").first.result.let { assertNull(it.look); assertNotNull(it.failedPoint) }
        // As recusas contadas pelo leitor são as do roteiro (que não conta as com o celular na mão).
        for ((name, x) in replays) {
            val (p, replay) = x
            fun rejected(u: FrameUse) = replay.uses.filterKeys { it != Step.HAND }.values.sumOf { it[u.ordinal] }
            assertEquals(p.result.rejectedNoFace, rejected(FrameUse.NO_FACE), name)
            assertEquals(p.result.rejectedEyesClosed, rejected(FrameUse.EYES_CLOSED), name)
            assertEquals(p.result.rejectedLowConfidence, rejected(FrameUse.LOW_CONFIDENCE), name)
        }
        assertTrue(of("rosto perdido").second.total(FrameUse.NO_FACE) > 50)
        of("olho fechado").second.uses.let { u ->
            assertTrue(u.getValue(Step.HAND)[FrameUse.EYES_CLOSED.ordinal] > 10 && u.getValue(Step.STILL)[FrameUse.EYES_CLOSED.ordinal] > 10)
        }
        of("não entregues").let { (p, r) -> assertEquals(p.sent.count { it.second == null }, r.total(FrameUse.UNDELIVERED)); assertTrue(r.total(FrameUse.UNDELIVERED) > 500) }
        assertTrue(of("sem pontos no começo").second.framesWithoutPoints > 30)
    }

    /** Uma saída que avisa o fim da fala dentro de `say` não quebra o teste nem a gravação. */
    @Test
    fun speechDoneFromInsideACallWaitsForItsEnd() {
        val p = LookPerson(synchronousSpeech = true).finish()
        assertNotNull(p.result.look)
        assertReplays(p)
    }

    @Test
    fun twoRunsInARowDoNotMix() {
        val first = LookPerson(seed = 5).finish()
        val again = LookPerson(seed = 6) { visible = step != Step.ARROWS || seconds % 3 > 1 }.finish()
        assertNotEquals(first.result, again.result)
        val before = text(bytes(first.recording))
        assertReplays(again)
        // O que chega depois do fim (última fala, tiques, quadros) não entra.
        repeat(100) { first.step() }
        assertEquals(before, text(bytes(first.recording)))
        assertReplays(first)
        assertEquals(1, first.recording.events.count { it is LookEvent.Start })
    }

    @Test
    fun overTheLimitTheTestGoesOnAndTheFileSaysSo() {
        val p = LookPerson(maxFrames = 1_000).finish()
        assertNotNull(p.result.look)
        val back = read(bytes(p.recording))
        assertTrue(back.truncated)
        assertEquals(1_000, back.events.count { it is LookEvent.Frame })
        val out = StringBuilder()
        assertEquals(3, runCli(arrayOf("olhar", temp(".zip", bytes(p.recording)).path), out, out))
        assertTrue("INCOMPLETA" in out && "\nBATE" !in out, "$out")

        // Quadros que nunca chegam ao roteiro também contam: a espera não cresce sem fim.
        val stuck = LookPerson(maxFrames = 50)
        stuck.start()
        repeat(500) { stuck.dropNext = true; stuck.step() }
        stuck.finish()
        assertTrue(stuck.recording.truncated)
        assertTrue(stuck.recording.events.count { it is LookEvent.Undelivered || it is LookEvent.Frame } <= 50)
    }

    /** Tamanho com a duração real: fala a ~19 caracteres por segundo, 30 quadros por segundo, ruído em todos os dígitos. */
    @Test
    fun aRealLengthRunFitsInTheChat() {
        val p = LookPerson(charsPerSecond = 19.0).finish()
        val b = bytes(p.recording)
        println("OLHAR gravação: ${p.result.durationMillis / 1000} s, ${p.sent.size} quadros, zip ${b.size} bytes, texto ${text(b).length} caracteres")
        assertTrue(p.result.durationMillis in 120_000L..180_000L)
        assertTrue(b.size in 1_000_000..5_000_000, "${b.size}")
    }

    @Test
    fun aChangedFileDoesNotMatch() {
        val good = text(bytes(LookPerson().finish().recording))
        val out = StringBuilder()
        // Um número do resumo trocado, e um quadro a menos no meio (com a contagem do fim certa).
        val summary = good.lines().first { it.startsWith("resumo hoje") }
        val lines = good.lines()
        val frame = lines.indices.filter { lines[it].startsWith("Q ") && " STILL " in lines[it] }[200]
        val total = lines.last { it.startsWith("fim") }.split(' ').last().toInt()
        val missing = lines.filterIndexed { i, _ -> i !in frame until frame + 60 }.let { kept ->
            val left = total - lines.subList(frame, frame + 60).size
            kept.map { if (it.startsWith("fim")) "fim completo $left" else it }
        }.joinToString("\n")
        for (changed in listOf(good.replace(summary, "$summary x"), missing)) {
            assertEquals(3, runCli(arrayOf("olhar", temp(".zip", zip(changed)).path), out, out))
            assertTrue("NÃO BATE" in out)
            out.clear()
        }
    }

    @Test
    fun badFilesGiveAClearError() {
        val whole = bytes(LookPerson().finish().recording)
        val good = text(whole)
        fun broken(name: String, b: ByteArray, says: String) {
            val err = StringBuilder()
            assertEquals(1, runCli(arrayOf("olhar", temp(".zip", b).path), StringBuilder(), err), name)
            assertTrue(says in err, "$name: $err")
        }
        broken("vazio", ByteArray(0), "não é um zip")
        broken("outro tipo", "oi".toByteArray(), "não é um zip")
        for (part in listOf(0.1, 0.5, 0.95)) broken("cortado", whole.copyOf((whole.size * part).toInt()), "cortado ou corrompido")
        broken("um byte trocado", whole.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }, "")
        broken("outro zip", zip(good, "outro.txt"), "não é uma gravação")
        broken("outro texto", zip("abc 1\n"), "não é uma gravação")
        broken("versão futura", zip(good.replaceFirst("teste-do-olhar 1", "teste-do-olhar 2")), "versão 2")
        broken("sem fim", zip(good.substringBefore("\nfim ")), "falta a linha final")
        broken("evento a menos", zip(good.replaceFirst(Regex("\nT \\d+"), "")), "eventos")
        broken("número inválido", zip(good.replaceFirst(Regex("\nT \\d+"), "\nT abc")), "linha")
        broken("faltam campos", zip(good.replaceFirst(Regex("\nS (\\d+) .*"), "\nS $1 1080")), "faltam campos")
        broken("tela impossível", zip(good.replaceFirst(Regex("\nS (\\d+) .*"), "\nS $1 0 0 1 1")), "linha")
        broken("etapa desconhecida", zip(good.replaceFirst(" PREPARATION ", " NADA ")), "linha")
        broken("sem cabeçalho", zip(good.replaceFirst(Regex("\nsemente .*"), "")), "semente")
        assertFailsWith<LookRecordingException> { read(whole, max = 100_000) }.let { assertTrue("grande demais" in it.message!!) }
        val err = StringBuilder()
        assertEquals(1, runCli(arrayOf("olhar", "/nao/existe.zip"), err, err))
        for (args in listOf(arrayOf("olhar"), arrayOf("olhar", "a.zip", "--csv"), arrayOf("olhar", "a.zip", "b"))) assertEquals(2, runCli(args, err, err))
    }

    @Test
    fun theTableHasOneFramePerLine() {
        val p = LookPerson { dropNext = (seconds * 30).toInt() % 11 == 0 }.finish()
        val csv = temp(".csv")
        assertEquals(0, runCli(arrayOf("olhar", temp(".zip", bytes(p.recording)).path, "--csv", csv.path), StringBuilder(), StringBuilder()))
        val rows = csv.readLines().map { it.split(',') }
        val names = rows.first()
        assertEquals(names.size, names.toSet().size)
        assertEquals(p.sent.size, rows.size - 1)
        assertTrue(rows.all { it.size == names.size })
        fun List<String>.at(name: String) = this[names.indexOf(name)]
        val index = p.sent.indexOfLast { it.second != null }
        val last = rows[index + 1]
        assertEquals(p.sent[index].first!!.points[MESH.indexOf(468) * 2 + 1], last.at("p468_y").toFloat())
        assertEquals(p.sent[index].first!!.matrix[12], last.at("m12").toFloat())
        assertEquals(p.sent[index].second!!.irisRightY, last.at("iris_dir_y").toFloat())
        assertEquals(p.sent[index].second!!.irisDiameterPx, last.at("iris_px").toFloat())
        val first = rows.first { it.getOrNull(names.indexOf("etapa")) == "CALIBRATION" && it.at("aceito") == "1" }
        assertEquals(PHONE.widthCm / 2, first.at("alvo_x_cm").toFloat())
        assertEquals(PHONE.heightCm / 2, first.at("alvo_y_cm").toFloat())
        assertEquals(97 / 401.9f * 2.54f, first.at("area_topo_cm").toFloat())
        assertTrue(rows.any { it.at("uso") == "nao_entregue" && it.at("p33_x").isNotEmpty() && it.at("iris_esq_x").isEmpty() })
        // Cada alvo parado tem quadros aceitos, na mesma coleta.
        val still = rows.filter { it.at("etapa") == "STILL" && it.at("aceito") == "1" }
        assertEquals((0..23).map { "$it" }.toSet(), still.map { it.at("alvo") }.toSet())
        assertEquals(1, still.map { it.at("coleta") }.toSet().size)
    }
}
