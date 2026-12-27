package io.github.takeshinishikawa.comunicador.lab.recording

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Formato do arquivo: `.zip` com um texto UTF-8 ([ENTRY]) de linhas marcadas, campos separados por um espaço, na ordem: [MAGIC] e
 * versão; cabeçalho; eventos na ordem em que aconteceram; `resumo` (uma por linha da tela); `fim completo N` ou `fim incompleto N
 * motivo` (N = eventos; motivo = [Incomplete.code]). Linha com `#` é comentário.
 * Tempos em ns, absolutos (o do quadro tem base própria). Números com o texto de `Float.toString`, que volta exato; `-` = não há.
 * O leitor é `:tools:replay`. **Mudou uma linha ou a conta do roteiro deixou de ser a mesma: suba [VERSION].**
 */
internal object LookRecordingFormat {
    const val MAGIC = "teste-do-olhar"
    const val VERSION = 2
    const val ENTRY = "gravacao.txt"

    /** Prefixo do nome do arquivo; o `.gitignore` do repositório barra tudo o que começa assim. */
    const val FILE_PREFIX = "gravacao-olhar-"

    const val LAB_VERSION = "lab"
    const val DEVICE = "aparelho"
    const val MODE = "modo"
    const val RESOLUTION = "resolucao"
    const val MESH = "pontos"
    const val SEED = "semente"
    const val ROTATION = "rotacao"
    const val SUMMARY = "resumo"
    const val END = "fim"
    const val COMPLETE = "completo"
    const val INCOMPLETE = "incompleto"

    const val PLACE = "L"
    const val SCREEN = "S"
    const val START = "I"
    const val TICK = "T"
    const val SPEECH_DONE = "F"
    const val TURN = "G"
    const val TOUCH_DOWN = "D"
    const val TOUCH = "U"
    const val PAUSE = "P"
    const val RESUME = "C"
    const val END_EARLY = "E"
    const val FRAME = "Q"
    const val UNDELIVERED = "N"
    const val NONE = "-"

    const val MATRIX_SIZE = 16

    /** Os números que o teste usa, na ordem da linha [FRAME]. Sem `eyeLook*` nem luminância: no replay ficam `NaN`. */
    val FEATURE_COLUMNS = listOf(
        "iris_esq_x", "iris_esq_y", "iris_dir_x", "iris_dir_y", "abertura_esq", "abertura_dir", "piscada_esq", "piscada_dir",
        "yaw", "pitch", "roll", "z_cm", "rosto_x", "rosto_y", "iris_px",
    )

    private val GUIDE = listOf(
        "# L t esquerda topo larguraTela alturaTela | S t largura altura xdpi ydpi | I t (começou) | T t (tique) | F t fala audivel",
        "# G t rotacao | D t (encostou) | U t (soltou) | P t motivo | C t (continuou) | E t (encerrou antes)",
        "# Q t MOMENTO tsQuadro rosto blendshapes qualidade ${FEATURE_COLUMNS.joinToString(" ")} PONTOS",
        "# N t MOMENTO PONTOS (quadro não entregue ao teste)",
        "# MOMENTO = etapa alvoX alvoY seta colhendo posicao noLugar fala (o que o teste pedia quando o quadro chegou)",
        "# PONTOS = - ou: tsQuadro chegada rosto larguraQuadro alturaQuadro rotacaoQuadro nPontos x0 y0 x1 y1… nMatriz m0 m1…",
    )

    /** Escreve o zip inteiro em [out], sem fechá-lo. Demora 1 s ou mais no aparelho: nunca na thread principal. */
    fun write(r: LookRecording, out: OutputStream) {
        val zip = ZipOutputStream(out)
        zip.putNextEntry(ZipEntry(ENTRY))
        val line = StringBuilder(2_048)
        fun put(vararg fields: Any) {
            fields.forEachIndexed { i, f -> (if (i > 0) line.append(' ') else line).append(f) }
            zip.write(line.append('\n').toString().toByteArray())
            line.setLength(0)
        }
        put(MAGIC, VERSION)
        put(LAB_VERSION, oneLine(r.info.labVersion))
        put(DEVICE, oneLine(r.info.device))
        put(MODE, oneLine(r.info.mode))
        put(RESOLUTION, oneLine(r.info.resolution))
        put(MESH, r.meshIndices.joinToString(" "))
        put(SEED, r.seed)
        put(ROTATION, r.initialRotation)
        GUIDE.forEach { put(it) }
        for (e in r.events) {
            when (e) {
                is LookEvent.Place -> put(PLACE, e.t, e.leftPx, e.topPx, e.displayWidthPx, e.displayHeightPx)
                is LookEvent.Screen -> e.geometry.let { put(SCREEN, e.t, it.widthPx, it.heightPx, it.xdpi, it.ydpi) }
                is LookEvent.Start -> put(START, e.t)
                is LookEvent.Tick -> put(TICK, e.t)
                is LookEvent.SpeechDone -> put(SPEECH_DONE, e.t, e.id, bit(e.audible))
                is LookEvent.Rotation -> put(TURN, e.t, e.degrees)
                is LookEvent.TouchDown -> put(TOUCH_DOWN, e.t)
                is LookEvent.Touch -> put(TOUCH, e.t)
                is LookEvent.Pause -> put(PAUSE, e.t, e.reason.name)
                is LookEvent.Resume -> put(RESUME, e.t)
                is LookEvent.EndEarly -> put(END_EARLY, e.t)
                is LookEvent.Frame -> {
                    line.append(FRAME).append(' ').append(e.t)
                    moment(line, e.moment)
                    val f = e.features
                    line.append(' ').append(f.tsNanos).append(' ').append(bit(f.facePresent)).append(' ').append(bit(f.hasBlendshapes))
                        .append(' ').append(f.qualityFlags.bits)
                    for (v in floatArrayOf(
                        f.irisLeftX, f.irisLeftY, f.irisRightX, f.irisRightY, f.openLeft, f.openRight, f.eyeBlinkLeft, f.eyeBlinkRight,
                        f.headYaw, f.headPitch, f.headRoll, f.headZ, f.faceX, f.faceY, f.irisDiameterPx,
                    )) line.append(' ').append(v)
                    points(line, e.points)
                    put()
                }
                is LookEvent.Undelivered -> {
                    line.append(UNDELIVERED).append(' ').append(e.t)
                    moment(line, e.moment)
                    points(line, e.points)
                    put()
                }
            }
        }
        r.summary.forEach { put(SUMMARY, oneLine(it)) }
        r.incomplete.let { if (it == null) put(END, COMPLETE, r.events.size) else put(END, INCOMPLETE, r.events.size, it.code) }
        zip.closeEntry()
        zip.finish()
    }

    private fun moment(line: StringBuilder, m: LookMoment) {
        line.append(' ').append(m.step.name).append(' ').append(m.target?.xFrac ?: NONE).append(' ').append(m.target?.yFrac ?: NONE)
            .append(' ').append(m.arrow?.name ?: NONE).append(' ').append(bit(m.collecting))
            .append(' ').append(m.place?.name ?: NONE).append(' ').append(bit(m.inPlace)).append(' ').append(m.spoken?.name ?: NONE)
    }

    private fun points(line: StringBuilder, p: RecordedPoints?) {
        if (p == null) {
            line.append(' ').append(NONE)
            return
        }
        line.append(' ').append(p.tsNanos).append(' ').append(p.arrivedNanos).append(' ').append(bit(p.facePresent)).append(' ')
            .append(p.imageWidth).append(' ').append(p.imageHeight).append(' ').append(p.rotationDegrees)
        for (values in arrayOf(p.points, p.matrix)) {
            line.append(' ').append(values.size)
            for (v in values) line.append(' ').append(v)
        }
    }

    private fun bit(b: Boolean) = if (b) 1 else 0

    private fun oneLine(s: String) = s.replace('\n', ' ').replace('\r', ' ')
}
