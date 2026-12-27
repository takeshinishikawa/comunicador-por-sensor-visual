package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import io.github.takeshinishikawa.comunicador.gaze.EightWay
import io.github.takeshinishikawa.comunicador.gaze.GridTarget
import io.github.takeshinishikawa.comunicador.gaze.LookPrompt
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol
import io.github.takeshinishikawa.comunicador.gaze.ScreenGeometry
import io.github.takeshinishikawa.comunicador.lab.recording.Incomplete
import io.github.takeshinishikawa.comunicador.lab.recording.LookEvent
import io.github.takeshinishikawa.comunicador.lab.recording.LookMoment
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecording
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecordingFormat
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecordingInfo
import io.github.takeshinishikawa.comunicador.lab.recording.RecordedPoints
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Arquivo que não é uma gravação legível; a mensagem diz por quê. */
internal class LookRecordingException(message: String) : IOException(message)

/** Lê e valida o arquivo de [LookRecordingFormat]. O arquivo vem de fora: tudo é conferido, e o texto lido tem teto. */
internal object LookRecordingReader {
    /** 18.000 quadros de ~1,5 mil caracteres dão ~27 MB. */
    const val MAX_TEXT_BYTES = 64L * 1024 * 1024

    fun read(input: InputStream, maxTextBytes: Long = MAX_TEXT_BYTES): LookRecording = try {
        val zip = ZipInputStream(input)
        val entry = zip.nextEntry ?: throw LookRecordingException("não é um zip")
        if (entry.name != LookRecordingFormat.ENTRY) throw LookRecordingException("o zip não tem ${LookRecordingFormat.ENTRY}: não é uma gravação do Teste do olhar")
        val parser = Parser()
        // Ler até o fim confere também o CRC do zip.
        Limited(zip, maxTextBytes).bufferedReader().forEachLine(parser::line)
        parser.finish()
    } catch (e: LookRecordingException) {
        throw e
    } catch (e: IOException) { // EOFException, ZipException
        throw LookRecordingException("arquivo cortado ou corrompido (${e.message ?: e.javaClass.simpleName})")
    }

    private class Limited(input: InputStream, private var left: Long) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it) }
        private fun count(n: Int) {
            left -= n
            if (left < 0) throw LookRecordingException("texto grande demais para uma gravação")
        }
    }

    private class Parser {
        private var number = 0
        private val header = HashMap<String, String>()
        private val events = ArrayList<LookEvent>()
        private val summary = ArrayList<String>()
        private var mesh: List<Int> = emptyList()
        private var started = false
        private var end: List<String>? = null

        fun line(text: String) {
            number++
            try {
                parse(text)
            } catch (e: LookRecordingException) {
                throw e
            } catch (e: IllegalArgumentException) { // número, enum ou tela inválidos
                bad(e.message)
            } catch (e: IndexOutOfBoundsException) {
                bad("faltam campos")
            }
        }

        fun finish(): LookRecording {
            val last = end ?: throw LookRecordingException("arquivo cortado: falta a linha final")
            fun text(key: String) = header[key] ?: throw LookRecordingException("cabeçalho sem $key")
            if (!started || mesh.isEmpty()) throw LookRecordingException("gravação sem o começo do teste ou sem a lista de pontos")
            return LookRecording(
                LookRecordingInfo(
                    text(LookRecordingFormat.LAB_VERSION), text(LookRecordingFormat.DEVICE), text(LookRecordingFormat.MODE), text(LookRecordingFormat.RESOLUTION),
                ),
                seed = text(LookRecordingFormat.SEED).toLongOrNull() ?: throw LookRecordingException("semente inválida"),
                initialRotation = text(LookRecordingFormat.ROTATION).toIntOrNull() ?: throw LookRecordingException("rotação inválida"),
                meshIndices = mesh, events = events, incomplete = last.getOrNull(3)?.let { c -> Incomplete.entries.first { it.code == c } }, summary = summary,
            )
        }

        private fun bad(why: String?): Nothing = throw LookRecordingException("linha $number inválida: ${why ?: "?"}")

        private fun parse(text: String) {
            if (number == 1) {
                val magic = text.split(' ')
                if (magic[0] != LookRecordingFormat.MAGIC) bad("não é uma gravação do Teste do olhar")
                if (magic.getOrNull(1) == "1") throw LookRecordingException("versão 1 do arquivo, de antes do molde: o commit c04f4b6 a lê")
                if (magic.getOrNull(1) == "2") throw LookRecordingException("versão 2 do arquivo, com a parte do celular na mão: o commit 9f79fca a lê")
                if (magic.getOrNull(1) != "${LookRecordingFormat.VERSION}") {
                    throw LookRecordingException("versão ${magic.getOrNull(1)} do arquivo desconhecida: esta ferramenta lê a ${LookRecordingFormat.VERSION}")
                }
                return
            }
            if (end != null) bad("há linhas depois do fim")
            if (text.startsWith("#")) return
            val tag = text.substringBefore(' ')
            val rest = text.substringAfter(' ', "")
            when (tag) {
                LookRecordingFormat.LAB_VERSION, LookRecordingFormat.DEVICE, LookRecordingFormat.MODE, LookRecordingFormat.RESOLUTION,
                LookRecordingFormat.SEED, LookRecordingFormat.ROTATION -> if (header.put(tag, rest) != null) bad("$tag repetido")
                LookRecordingFormat.MESH -> mesh = rest.split(' ').map { it.toInt() }
                LookRecordingFormat.SUMMARY -> summary += rest
                LookRecordingFormat.END -> {
                    val f = text.split(' ')
                    val known = when (f[1]) {
                        LookRecordingFormat.COMPLETE -> f.size == 3
                        LookRecordingFormat.INCOMPLETE -> f.size == 4 && Incomplete.entries.any { it.code == f[3] }
                        else -> false
                    }
                    if (!known) bad("fim desconhecido")
                    if (f[2].toInt() != events.size) bad("há ${events.size} eventos e deveria haver ${f[2]}")
                    end = f
                }
                else -> event(Fields(text.split(' ')))
            }
        }

        private fun event(f: Fields) {
            val tag = f.next()
            val t = f.long()
            events.lastOrNull()?.let { if (t < it.t) bad("tempo voltou") }
            val e = when (tag) {
                LookRecordingFormat.PLACE -> LookEvent.Place(t, f.int(), f.int(), f.int(), f.int())
                LookRecordingFormat.SCREEN -> LookEvent.Screen(t, ScreenGeometry(f.int(), f.int(), f.float(), f.float()))
                LookRecordingFormat.START -> LookEvent.Start(t).also {
                    if (started) bad("o teste começa duas vezes")
                    started = true
                }
                LookRecordingFormat.TICK -> LookEvent.Tick(t)
                LookRecordingFormat.SPEECH_DONE -> LookEvent.SpeechDone(t, f.int(), f.bit())
                LookRecordingFormat.TURN -> LookEvent.Rotation(t, f.int())
                LookRecordingFormat.TOUCH_DOWN -> LookEvent.TouchDown(t)
                LookRecordingFormat.TOUCH -> LookEvent.Touch(t)
                LookRecordingFormat.PAUSE -> LookEvent.Pause(t, LookTestProtocol.PauseReason.valueOf(f.next()))
                LookRecordingFormat.RESUME -> LookEvent.Resume(t)
                LookRecordingFormat.END_EARLY -> LookEvent.EndEarly(t)
                LookRecordingFormat.FRAME -> frame(t, f)
                LookRecordingFormat.UNDELIVERED -> LookEvent.Undelivered(t, moment(f), points(f) ?: bad("quadro não entregue sem pontos"))
                else -> bad("marca desconhecida")
            }
            f.end()
            events += e
        }

        private fun moment(f: Fields): LookMoment {
            val step = LookTestProtocol.Step.valueOf(f.next())
            val x = f.next()
            val y = f.next()
            val target = if (x == LookRecordingFormat.NONE) null else GridTarget(x.toFloat(), y.toFloat())
            fun <T> optional(read: (String) -> T): T? = f.next().takeIf { it != LookRecordingFormat.NONE }?.let(read)
            return LookMoment(step, target, optional(EightWay::valueOf), f.bit(), optional(::bit), optional(LookPrompt::valueOf))
        }

        private fun frame(t: Long, f: Fields): LookEvent {
            val moment = moment(f)
            val base = FaceFeatures.noFace(f.long())
            return LookEvent.Frame(
                t, moment,
                // Na ordem de FEATURE_COLUMNS.
                base.copy(
                    facePresent = f.bit(), hasBlendshapes = f.bit(), qualityFlags = QualityFlags(f.int()),
                    irisLeftX = f.float(), irisLeftY = f.float(), irisRightX = f.float(), irisRightY = f.float(),
                    openLeft = f.float(), openRight = f.float(), eyeBlinkLeft = f.float(), eyeBlinkRight = f.float(),
                    headYaw = f.float(), headPitch = f.float(), headRoll = f.float(), headZ = f.float(),
                    faceX = f.float(), faceY = f.float(), irisDiameterPx = f.float(),
                ),
                points(f)?.also { if (it.tsNanos != base.tsNanos) bad("pontos de outro quadro") },
            )
        }

        private fun points(f: Fields): RecordedPoints? {
            val first = f.next()
            if (first == LookRecordingFormat.NONE) return null
            return RecordedPoints(
                tsNanos = first.toLong(), arrivedNanos = f.long(), facePresent = f.bit(),
                imageWidth = f.int(), imageHeight = f.int(), rotationDegrees = f.int(),
                points = f.floats(mesh.size * 2), matrix = f.floats(LookRecordingFormat.MATRIX_SIZE),
            )
        }

        private fun bit(text: String): Boolean = when (text) {
            "0" -> false
            "1" -> true
            else -> bad("esperava 0 ou 1")
        }

        private inner class Fields(private val all: List<String>) {
            private var i = 0
            fun next(): String = all[i++]
            fun long() = next().toLong()
            fun int() = next().toInt()
            fun float() = next().toFloat()
            fun bit() = bit(next())

            /** Quantidade e valores: nenhum ou exatamente [full]. */
            fun floats(full: Int): FloatArray {
                val n = int()
                if (n != 0 && n != full) bad("$n valores em vez de $full")
                return FloatArray(n) { float() }
            }

            fun end() {
                if (i != all.size) bad("campos a mais")
            }
        }
    }
}
