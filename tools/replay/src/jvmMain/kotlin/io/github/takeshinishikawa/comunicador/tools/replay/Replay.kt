package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.testing.Ffs
import io.github.takeshinishikawa.comunicador.core.testing.FfsFormatException
import io.github.takeshinishikawa.comunicador.gaze.CalibratedDirectionEstimator
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibration
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibrationCollector
import io.github.takeshinishikawa.comunicador.gaze.LongBlinkDetector
import io.github.takeshinishikawa.comunicador.gaze.SignalVariant
import java.io.File
import java.io.IOException
import kotlin.system.exitProcess

/**
 * Replay de uma série `.ffs` (TK-067; ADR-008): passa os quadros pelos componentes **reais** de `:gaze` e imprime os
 * eventos, uma linha por evento, com o tempo em ms desde o 1º quadro.
 *
 * 1. Os primeiros quadros vão para a coleta de calibração de direção padrão ([DirectionCalibrationCollector]: centro
 *    2 s, cima, baixo, esquerda, direita 1,5 s cada) — a série precisa começar com esse roteiro.
 * 2. Calibrou: cada quadro seguinte passa pelo [CalibratedDirectionEstimator] das variantes calibradas (padrões, sem
 *    filtro) e pelo [LongBlinkDetector] com as referências da calibração. Falhou: só a piscada longa, com limites fixos.
 *
 * Linhas: `CALIBRACAO`, `DIRECAO` (troca de direção por variante, inclusive `UNKNOWN` em piscadas e sem rosto),
 * `PISCADA_LONGA` e `FIM`. Só números; nada é gravado.
 */
class Replay(private val out: Appendable) {
    private val collector = DirectionCalibrationCollector()
    private var estimators: List<CalibratedDirectionEstimator> = emptyList()
    private var lastDirection: Array<Direction?> = emptyArray()
    private var blink: LongBlinkDetector? = null
    private var firstNanos = Long.MIN_VALUE
    private var frames = 0
    private var events = 0

    /** Processa um quadro. */
    fun onFrame(f: FaceFeatures) {
        if (firstNanos == Long.MIN_VALUE) firstNanos = f.tsNanos
        frames++
        if (collector.state == DirectionCalibrationCollector.State.RUNNING) {
            collector.onFrame(f)
            when (collector.state) {
                DirectionCalibrationCollector.State.DONE -> calibrated(f, checkNotNull(collector.result))
                DirectionCalibrationCollector.State.FAILED -> {
                    emit("CALIBRACAO t=${ms(f)} estado=FAILED")
                    blink = LongBlinkDetector(calibration = null)
                }
                DirectionCalibrationCollector.State.RUNNING -> Unit
            }
            return
        }
        estimators.forEachIndexed { i, e ->
            val d = e.update(f).direction
            if (d != lastDirection[i]) {
                lastDirection[i] = d
                emit("DIRECAO t=${ms(f)} variante=${e.variant} direcao=$d")
            }
        }
        blink?.update(f)?.let { ev -> emit("PISCADA_LONGA t=${ms(ev.tsNanos)} duracaoMs=${ev.holdMillis}") }
    }

    /** Fecha o replay (linha `FIM`). */
    fun finish() {
        if (collector.state == DirectionCalibrationCollector.State.RUNNING) emit("CALIBRACAO estado=INCOMPLETA")
        out.append("FIM quadros=$frames eventos=$events\n")
    }

    private fun calibrated(f: FaceFeatures, cal: DirectionCalibration) {
        val variants = SignalVariant.entries.filter { cal.forVariant(it) != null }
        estimators = variants.map { CalibratedDirectionEstimator(cal, it) }
        lastDirection = arrayOfNulls(estimators.size)
        blink = LongBlinkDetector(cal)
        val weak = variants.joinToString(";") { v -> "$v:" + cal.weakSides(v).joinToString(",").ifEmpty { "-" } }
        val horizontal = cal.blendshapes?.horizontalSource?.toString() ?: "-"
        emit("CALIBRACAO t=${ms(f)} estado=DONE variantes=${variants.joinToString(",")} horizontalBlend=$horizontal fracos=$weak")
    }

    private fun emit(line: String) {
        events++
        out.append(line).append('\n')
    }

    private fun ms(f: FaceFeatures): Long = ms(f.tsNanos)
    private fun ms(tsNanos: Long): Long = (tsNanos - firstNanos) / 1_000_000L
}

/** Roda o replay de [lines] (texto `.ffs`) em [out]. */
fun replay(lines: Sequence<String>, out: Appendable) {
    val r = Replay(out)
    Ffs.read(lines).forEach(r::onFrame)
    r.finish()
}

private const val USAGE = "uso: replay <arquivo.ffs> | olhar <gravacao.zip> [--csv </fora/do/repositorio/saida.csv>]"

/** Ponto de entrada testável: 0 = ok, 1 = arquivo inválido ou ilegível, 2 = argumentos errados; `olhar`: ver [runLookCli]. */
fun runCli(args: Array<String>, out: Appendable, err: Appendable): Int {
    if (args.firstOrNull() == "olhar") {
        val file = args.getOrNull(1)?.takeUnless { it.startsWith("-") }
        val csv = args.getOrNull(3)?.takeUnless { it.startsWith("-") }
        if (file != null && args.size == 2) return runLookCli(File(file), null, out, err)
        if (file != null && args.size == 4 && args[2] == "--csv" && csv != null) return runLookCli(File(file), File(csv), out, err)
        err.append(USAGE).append('\n')
        return 2
    }
    if (args.size != 1 || args[0].startsWith("-")) {
        err.append(USAGE).append('\n')
        return 2
    }
    val file = File(args[0])
    if (!file.isFile) {
        err.append("arquivo não encontrado: ${file.path}\n")
        return 1
    }
    out.append("# replay arquivo=${file.name}\n")
    return try {
        file.bufferedReader().useLines { replay(it, out) }
        0
    } catch (e: FfsFormatException) {
        err.append("erro no .ffs: ${e.message}\n")
        1
    } catch (e: IOException) {
        err.append("não consegui ler ${file.path}: ${e.message}\n")
        1
    }
}

fun main(args: Array<String>) {
    val code = runCli(args, System.out, System.err)
    System.out.flush()
    exitProcess(code)
}
