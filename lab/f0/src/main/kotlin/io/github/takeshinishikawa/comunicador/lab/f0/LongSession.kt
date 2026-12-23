package io.github.takeshinishikawa.comunicador.lab.f0

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.takeshinishikawa.comunicador.vision.PipelineStats
import io.github.takeshinishikawa.comunicador.vision.device.DeviceSpecs
import io.github.takeshinishikawa.comunicador.vision.perf.LatencyHistogram
import io.github.takeshinishikawa.comunicador.vision.perf.PipelineWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date

/**
 * Arquivos da sessão longa (TK-041) no armazenamento interno do app (`files/sessoes_longas/`, fora do backup:
 * `allowBackup=false`). Só agregados por minuto; nada da câmera. Marcador em `SharedPreferences` (`lab_long_session`):
 * aberto ao começar, fechado ao encerrar. Marcador aberto na próxima abertura do lab = a sessão terminou sem encerrar
 * (app morto, falha, tela recriada): [recoverAbandoned] avisa e acrescenta uma linha de evento ao arquivo.
 */
internal object LongSessionFiles {
    private const val PREFS = "lab_long_session"
    private const val KEY_OPEN = "open"
    private const val KEY_FILE = "file"
    private const val KEY_START = "start_wall_ms"
    private const val KEY_FLUSH = "last_flush_wall_ms"
    private const val KEY_LINES = "lines"
    private const val KEY_LAST = "last_file"
    private const val KEEP_FILES = 10

    fun dir(context: Context): File = File(context.filesDir, "sessoes_longas").apply { mkdirs() }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Cria o arquivo da sessão com o cabeçalho e abre o marcador. Apaga os mais antigos além de [KEEP_FILES]. */
    fun create(context: Context, header: String): File {
        val d = dir(context)
        d.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP_FILES - 1)?.forEach { it.delete() }
        val file = File(d, "sessao_${fileStamp()}.csv")
        file.writeText(header + "\n")
        val now = System.currentTimeMillis()
        prefs(context).edit().putBoolean(KEY_OPEN, true).putString(KEY_FILE, file.name).putLong(KEY_START, now)
            .putLong(KEY_FLUSH, now).putInt(KEY_LINES, 0).commit()
        return file
    }

    fun onFlushed(context: Context, lines: Int) {
        val p = prefs(context)
        p.edit().putLong(KEY_FLUSH, System.currentTimeMillis()).putInt(KEY_LINES, p.getInt(KEY_LINES, 0) + lines).commit()
    }

    fun close(context: Context, file: File) {
        prefs(context).edit().putBoolean(KEY_OPEN, false).putString(KEY_LAST, file.name).commit()
    }

    /** Arquivo da última sessão (encerrada ou recuperada), se ainda existir. */
    fun lastFile(context: Context): File? =
        prefs(context).getString(KEY_LAST, null)?.let { File(dir(context), it) }?.takeIf { it.isFile }

    /**
     * Sessão anterior que não foi encerrada: devolve o aviso para a tela, acrescenta a linha de evento ao arquivo e
     * fecha o marcador. `null` se não havia sessão aberta.
     */
    fun recoverAbandoned(context: Context, eventLine: (String) -> String): String? {
        val p = prefs(context)
        if (!p.getBoolean(KEY_OPEN, false)) return null
        val name = p.getString(KEY_FILE, null) ?: return null.also { p.edit().putBoolean(KEY_OPEN, false).commit() }
        val start = p.getLong(KEY_START, 0L)
        val lastFlush = p.getLong(KEY_FLUSH, start)
        val lines = p.getInt(KEY_LINES, 0)
        val reason = exitReason(context, start)
        val file = File(dir(context), name)
        val event = "encerramento anormal: $reason; últimos dados gravados às ${clockLabel(Date(lastFlush))}"
        runCatching { if (file.isFile) file.appendText(eventLine(event) + "\n") }
        p.edit().putBoolean(KEY_OPEN, false).putString(KEY_LAST, name).commit()
        val minutes = (lastFlush - start) / 60_000
        return "A sessão longa anterior NÃO foi encerrada ($reason). Gravado: $lines minutos, até ~$minutes min do " +
            "início (às ${clockLabel(Date(lastFlush))}); até 5 min finais se perdem. Arquivo ${file.name} (exportável)."
    }

    /** Motivo da última saída do processo depois de [sinceWallMs] (API 30+), em palavras. */
    private fun exitReason(context: Context, sinceWallMs: Long): String {
        if (Build.VERSION.SDK_INT < 30) return "motivo desconhecido: Android < 11 não informa"
        val am = context.getSystemService(ActivityManager::class.java) ?: return "motivo desconhecido"
        val info = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 5) }.getOrNull()
            ?.firstOrNull { it.timestamp >= sinceWallMs }
            ?: return "sem registro do sistema (tela fechada ou recriada?)"
        val label = when (info.reason) {
            ApplicationExitInfo.REASON_CRASH -> "falha do app (Java/Kotlin)"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "falha nativa"
            ApplicationExitInfo.REASON_ANR -> "app travou (ANR)"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "sistema matou por memória baixa"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "uso excessivo de recurso"
            ApplicationExitInfo.REASON_USER_REQUESTED -> "fechado pelo usuário (forçar parada)"
            ApplicationExitInfo.REASON_USER_STOPPED -> "parado pelo usuário"
            ApplicationExitInfo.REASON_SIGNALED -> "processo morto por sinal ${info.status}"
            ApplicationExitInfo.REASON_EXIT_SELF -> "processo saiu sozinho"
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permissão mudou"
            ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependência morreu"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "falha ao iniciar"
            ApplicationExitInfo.REASON_OTHER -> "outro (ex.: removido dos recentes)"
            else -> "código ${info.reason}"
        }
        return "$label, às ${clockLabel(Date(info.timestamp))}"
    }
}

/**
 * Sessão longa em andamento (TK-041): uma linha por minuto (fps sustentado, p50/p95 de inferência, p95 das outras
 * etapas, entrega até a tela, temperatura da bateria, status térmico atual e máximo do minuto, headroom, PSS), escrita
 * em lote a cada [FLUSH_EVERY_MINUTES] min (o próprio registro não deve aquecer o aparelho). Thread principal, exceto
 * PSS e arquivo.
 */
internal class LongSessionRun(
    private val context: Context,
    private val specs: DeviceSpecs,
    private val configLabel: String,
) {
    val file: File = LongSessionFiles.create(context, csvLine(HEADER + deviceCsvHeader()))
    val startElapsedMillis: Long = SystemClock.elapsedRealtime()
    private val thermal = ThermalWatcher(context)
    private val delivery = LatencyHistogram()
    private val buffer = mutableListOf<String>()
    private var finished = false

    var minutes by mutableIntStateOf(0)
        private set
    var pending by mutableIntStateOf(0)
        private set
    var last by mutableStateOf<String?>(null)
        private set

    /** Cada resultado coletado: atraso do quadro chegar ao app até a coleta (fila + etapas de `:vision`). */
    fun onFrame(frameTsNanos: Long) {
        delivery.addNanos(SystemClock.elapsedRealtimeNanos() - frameTsNanos)
    }

    /** Fecha o minuto com a janela [w] de `:vision` (já zerada por quem chamou). */
    suspend fun tick(w: PipelineWindow, stats: PipelineStats, foreground: Boolean, orientation: String) {
        if (finished) return
        val minute = minutes + 1
        val battery = readBattery(context)
        val pss = withContext(Dispatchers.Default) { readPssMb() }
        if (finished) return // encerrada durante a leitura
        val d = delivery.stats()
        delivery.reset()
        val thermalNow = thermal.currentStatus()
        val thermalMax = thermal.maxStatus()
        thermal.resetMax()
        val headroom = thermal.headroom()
        buffer += csvLine(
            listOf(
                minute, clockLabel(), w.windowNanos / 1_000_000_000f, if (foreground) 1 else 0, w.results, w.fps,
                w.faceFraction * 100f, w.inference.p50Millis, w.inference.p95Millis, w.camera.p95Millis,
                w.conversion.p95Millis, d.p95Millis, battery.temperatureC, battery.levelPct, if (battery.charging) 1 else 0,
                thermalNow, thermalMax, headroom, pss, configLabel,
                if (stats.frameWidth > 0) "${stats.frameWidth}x${stats.frameHeight}" else null, orientation, null,
            ) + deviceCsvValues(specs),
        )
        minutes = minute
        pending = buffer.size
        last = "fps ${fmt(w.fps, 1)}  inf p95 ${fmt(w.inference.p95Millis, 1)} ms  bateria ${fmt(battery.temperatureC, 1)} °C  " +
            "térmico ${thermalLabel(thermalNow)} (máx ${thermalLabel(thermalMax)})  headroom ${fmt(headroom)}  PSS ${fmt(pss, 0)} MB" +
            if (foreground) "" else "  (2º PLANO: câmera parada)"
        if (minutes % FLUSH_EVERY_MINUTES == 0) flush()
    }

    private suspend fun flush() {
        if (buffer.isEmpty()) return
        val text = buffer.joinToString("\n", postfix = "\n")
        val n = buffer.size
        buffer.clear()
        pending = 0
        withContext(Dispatchers.IO) {
            file.appendText(text)
            LongSessionFiles.onFlushed(context, n)
        }
    }

    /** Encerramento normal: grava o que falta, uma linha de evento e fecha o marcador. */
    suspend fun finish() {
        if (finished) return
        flush()
        finished = true
        withContext(Dispatchers.IO) { file.appendText(eventLine("encerrada pelo botão Encerrar") + "\n") }
        LongSessionFiles.close(context, file)
        thermal.close()
    }

    /** A tela saiu sem encerrar (Activity destruída/recriada): grava na hora, marca o evento e fecha o marcador. */
    fun abortNow(event: String) {
        if (finished) return
        finished = true
        runCatching {
            file.appendText(buffer.joinToString("") { it + "\n" } + eventLine(event) + "\n")
            LongSessionFiles.onFlushed(context, buffer.size)
        }
        buffer.clear()
        LongSessionFiles.close(context, file)
        thermal.close()
    }

    fun eventLine(event: String): String = longSessionEventLine(event, specs)

    companion object {
        const val FLUSH_EVERY_MINUTES = 5
        val HEADER = listOf(
            "minuto", "hora", "janela_s", "primeiro_plano", "resultados", "fps", "rosto_pct", "inferencia_p50_ms",
            "inferencia_p95_ms", "camera_p95_ms", "conversao_p95_ms", "entrega_p95_ms", "bateria_c", "bateria_pct",
            "carregando", "termico", "termico_max_minuto", "headroom_10s", "pss_mb", "config", "res_recebida",
            "orientacao", "evento",
        )
    }
}

/** Linha só com hora e evento (resto vazio), mesmas colunas do cabeçalho. */
internal fun longSessionEventLine(event: String, specs: DeviceSpecs): String {
    val cols = LongSessionRun.HEADER.size
    val values = MutableList<Any?>(cols) { null }
    values[1] = clockLabel()
    values[cols - 1] = event
    return csvLine(values + deviceCsvValues(specs))
}
