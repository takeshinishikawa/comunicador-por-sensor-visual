package io.github.takeshinishikawa.comunicador.vision.landmarker

import android.content.Context
import android.content.ContextWrapper
import com.google.mediapipe.proto.MediaPipeLoggingProto.MediaPipeLogExtension
import com.google.mediapipe.tasks.core.logging.RemoteLoggingClient
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Prova que o MediaPipe real funciona com os substitutos vazios da telemetria (`com.google.android.datatransport`): sem
 * eles, ou com assinatura diferente, o Face Landmarker só cairia no aparelho, com o build verde.
 */
class TelemetryStubsTest {
    @Test
    fun `cliente de telemetria do MediaPipe liga e descarta o evento sem usar o contexto`() {
        val client = RemoteLoggingClient(OnlyApplicationContext())
        client.logEvent(MediaPipeLogExtension.getDefaultInstance())
    }

    /** Uma versão nova do MediaPipe pode chamar a telemetria de outra classe, que o teste acima não roda. */
    @Test
    fun `nenhuma outra classe do MediaPipe usa a telemetria`() {
        val users = listOf(RemoteLoggingClient::class.java, FaceLandmarker::class.java).flatMap { type ->
            ZipFile(type.protectionDomain.codeSource.location.toURI().path).use { jar ->
                jar.entries().asSequence().filter { it.name.endsWith(".class") }.filter { entry ->
                    val bytecode = jar.getInputStream(entry).use { it.readBytes() }.toString(Charsets.ISO_8859_1)
                    TELEMETRY.any { it in bytecode }
                }.map { it.name }.toList()
            }
        }
        assertEquals(listOf("com/google/mediapipe/tasks/core/logging/RemoteLoggingClient.class"), users)
    }

    /** Qualquer outra chamada estoura (android.jar de teste, "not mocked"). */
    private class OnlyApplicationContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }

    private companion object {
        val TELEMETRY = listOf("com/google/android/datatransport", "com/google/firebase")
    }
}
