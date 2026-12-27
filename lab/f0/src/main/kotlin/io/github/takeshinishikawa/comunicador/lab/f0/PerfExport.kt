package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.takeshinishikawa.comunicador.vision.device.DeviceSpecs
import io.github.takeshinishikawa.comunicador.vision.perf.StageStats
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Utilidades de medição e exportação do lab (TK-039/041/045). Só agregados numéricos: nada da câmera.

/** Ficha do aparelho repetida em cada linha dos CSVs (juntar CSVs de aparelhos diferentes sem perder a origem). */
internal fun deviceCsvHeader(): List<String> = listOf("modelo", "soc", "ram_gib", "android", "versao_app")

internal fun deviceCsvValues(specs: DeviceSpecs): List<Any?> = listOf(
    "${specs.manufacturer} ${specs.model}",
    listOfNotNull(specs.socManufacturer, specs.socModel).joinToString(" ").ifBlank { "?" },
    "%.1f".format(Locale.ROOT, specs.totalRamBytes / 1_073_741_824.0),
    "API ${specs.sdkInt} (Android ${Build.VERSION.RELEASE})",
    BuildConfig.VERSION_NAME,
)

/**
 * Uma linha CSV (separador vírgula, ponto decimal, `Locale.ROOT`). `Float`/`Double` com até 2 casas, `NaN`/`null` =
 * célula vazia; texto com vírgula, aspas ou quebra de linha vai entre aspas.
 */
internal fun csvLine(values: List<Any?>): String = values.joinToString(",") { v ->
    when (v) {
        null -> ""
        is Float -> if (v.isFinite()) "%.2f".format(Locale.ROOT, v) else ""
        is Double -> if (v.isFinite()) "%.2f".format(Locale.ROOT, v) else ""
        else -> {
            val s = v.toString()
            if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
        }
    }
}

/** p50 e p95 de uma etapa, para as colunas `<nome>_p50_ms,<nome>_p95_ms`. */
internal fun stageCsv(s: StageStats): List<Any?> = listOf(s.p50Millis, s.p95Millis)

internal fun fileStamp(date: Date = Date()): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(date)

internal fun clockLabel(date: Date = Date()): String = SimpleDateFormat("HH:mm", Locale.ROOT).format(date)

/** Nome de arquivo seguro a partir do modelo do aparelho. */
internal fun safeName(s: String): String = s.replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_').take(40)

/** Grava [content] em `cache/export/[fileName]` e abre a folha de compartilhamento do Android. */
internal fun shareCsvText(context: Context, fileName: String, content: String) {
    val dir = File(context.cacheDir, "export").apply { mkdirs() }
    // Só o último de cada tipo fica: apaga exportações antigas (são cópias de agregados, refeitas a cada toque).
    dir.listFiles()?.filter { it.name != fileName }?.forEach { it.delete() }
    val file = File(dir, fileName)
    file.writeText(content)
    shareFile(context, file, fileName)
}

/** Abre a folha de compartilhamento para [file] (precisa estar num caminho de `res/xml/export_paths.xml`). */
internal fun shareFile(context: Context, file: File, subject: String, mime: String = "text/csv", title: String = "Exportar CSV") {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.export", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, subject)
        clipData = ClipData.newRawUri(subject, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

/** PSS total do processo em MB (`Debug.MemoryInfo`, sem permissão). Leva de alguns a dezenas de ms: fora da principal. */
internal fun readPssMb(): Float {
    val mi = Debug.MemoryInfo()
    Debug.getMemoryInfo(mi)
    return mi.totalPss / 1024f
}

/** Leitura da bateria pelo broadcast fixo `ACTION_BATTERY_CHANGED` (sem permissão, sem receptor registrado). */
internal data class BatteryReading(val temperatureC: Float, val levelPct: Int, val charging: Boolean)

internal fun readBattery(context: Context): BatteryReading {
    // Receptor nulo = só lê o último broadcast fixo (o sistema não exige flag de exportação nesse caso).
    val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return BatteryReading(Float.NaN, -1, false)
    val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    return BatteryReading(
        temperatureC = if (temp == Int.MIN_VALUE) Float.NaN else temp / 10f,
        levelPct = if (level >= 0 && scale > 0) level * 100 / scale else -1,
        charging = plugged != 0,
    )
}

/**
 * Estado térmico (arquitetura §4 "Térmica"): status atual (API 29+; -1 antes), maior status visto desde [resetMax]
 * (ouvinte `addThermalStatusListener`, API 29+) e `getThermalHeadroom(10)` (API 30+; `NaN` antes ou sem suporte).
 * O headroom deve ser lido no máximo 1×/s (o sistema limita): o lab lê 1× por minuto ou por configuração.
 */
internal class ThermalWatcher(context: Context) : AutoCloseable {
    private val pm = context.getSystemService(PowerManager::class.java)
    private var maxStatus = currentStatus()
    private val listener: Any? = if (Build.VERSION.SDK_INT >= 29 && pm != null) {
        PowerManager.OnThermalStatusChangedListener { s -> if (s > maxStatus) maxStatus = s }
            .also { pm.addThermalStatusListener(ContextCompat.getMainExecutor(context), it) }
    } else {
        null
    }

    fun currentStatus(): Int = if (Build.VERSION.SDK_INT >= 29 && pm != null) pm.currentThermalStatus else -1

    /** Maior status desde o último [resetMax] (ou desde a criação). */
    fun maxStatus(): Int = maxOf(maxStatus, currentStatus())

    fun resetMax() {
        maxStatus = currentStatus()
    }

    fun headroom(): Float = if (Build.VERSION.SDK_INT >= 30 && pm != null) pm.getThermalHeadroom(10) else Float.NaN

    override fun close() {
        if (Build.VERSION.SDK_INT >= 29 && pm != null && listener is PowerManager.OnThermalStatusChangedListener) {
            pm.removeThermalStatusListener(listener)
        }
    }
}

internal fun thermalLabel(status: Int): String = when (status) {
    -1 -> "— (API < 29)"
    0 -> "NENHUM"
    1 -> "LEVE"
    2 -> "MODERADO"
    3 -> "SEVERO"
    4 -> "CRÍTICO"
    5 -> "EMERGÊNCIA"
    6 -> "DESLIGANDO"
    else -> "?$status"
}
