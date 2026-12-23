package io.github.takeshinishikawa.comunicador.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Sessão ONNX Runtime do modelo Piper (VITS), criada **uma vez** (de um `ByteBuffer` direto) e reaproveitada. Entradas `input`, `input_lengths`,
 * `scales` (+ `sid` = 0 se o modelo tiver); saída float `[1, 1, 1, amostras]`. CPU, [threads] threads intra-op, sem
 * espera ativa (não disputa CPU com a câmera). Não é seguro chamar [run] de duas threads ao mesmo tempo (o motor usa
 * uma thread só); [terminate] pode vir de qualquer thread.
 */
internal class PiperOnnxModel(model: ByteBuffer, val threads: Int) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val hasSid: Boolean
    private val lock = Any()
    private var current: OrtSession.RunOptions? = null

    init {
        session = OrtSession.SessionOptions().use { opts ->
            opts.setIntraOpNumThreads(threads)
            opts.setInterOpNumThreads(1)
            opts.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            opts.addConfigEntry("session.intra_op.allow_spinning", "0")
            env.createSession(model, opts) // buffer direto (mapeado do APK); o ORT copia o que precisa
        }
        hasSid = "sid" in session.inputNames
    }

    /** Executa o modelo. Lança `OrtException` se falhar ou se [terminate] interromper. */
    fun run(t: PiperTensors): FloatArray {
        val options = OrtSession.RunOptions()
        synchronized(lock) { current = options }
        val tensors = ArrayList<OnnxTensor>(4)
        try {
            val inputs = LinkedHashMap<String, OnnxTensor>()
            fun add(name: String, tensor: OnnxTensor) {
                tensors += tensor
                inputs[name] = tensor
            }
            add("input", OnnxTensor.createTensor(env, LongBuffer.wrap(t.ids), t.inputShape))
            add("input_lengths", OnnxTensor.createTensor(env, LongBuffer.wrap(t.inputLengths), longArrayOf(1)))
            add("scales", OnnxTensor.createTensor(env, FloatBuffer.wrap(t.scales), longArrayOf(3)))
            if (hasSid) add("sid", OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(0)), longArrayOf(1)))
            return session.run(inputs, options).use { result ->
                val audio = (result.get(0) as OnnxTensor).floatBuffer
                FloatArray(audio.remaining()).also { audio.get(it) }
            }
        } finally {
            tensors.forEach { it.close() }
            synchronized(lock) {
                current = null
                options.close()
            }
        }
    }

    /** Interrompe a execução em curso, se houver (ela lança `OrtException`). */
    fun terminate() {
        synchronized(lock) {
            try {
                current?.setTerminate(true)
            } catch (_: OrtException) {
                // Execução já terminou: nada a interromper.
            }
        }
    }

    override fun close() {
        session.close()
    }
}
