package io.github.takeshinishikawa.comunicador.safety

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import io.github.takeshinishikawa.comunicador.core.port.BellSessionStore
import io.github.takeshinishikawa.comunicador.core.port.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus

/**
 * A campainha do app, com som de alarme e [BellService]. Criar **uma vez por processo**, com o [scope] do app (não o da
 * tela), e chamar [BellController.resume] depois de ler os ajustes.
 */
fun androidBell(context: Context, scope: CoroutineScope, store: BellSessionStore, capMinutes: () -> Int): BellController {
    lateinit var bell: BellController
    val sound = SoundWithService(context.applicationContext, AlarmTone()) { bell.silence() }
    bell = BellController(
        sound = sound,
        store = store,
        // Conta também o tempo em que o aparelho dormiu.
        clock = Clock { SystemClock.elapsedRealtimeNanos() },
        wallClockMillis = System::currentTimeMillis,
        scope = scope + Dispatchers.Default, // abrir a faixa de áudio não pode travar a tela
        capMinutes = capMinutes,
    )
    return bell
}

/** [tone] acompanhado do [BellService] do começo ao fim da chamada, e sozinho no teste. O som vem primeiro e não depende do serviço. */
internal class SoundWithService(
    private val context: Context,
    private val tone: BellSound,
    private val onSilence: () -> Unit,
) : BellSound {
    private val service = Intent(context, BellService::class.java)

    override fun ring() {
        tone.ring()
        OngoingCall.silence = onSilence
        try {
            // startService, e não startForegroundService: este derruba o app se a chamada acabar antes de o serviço abrir,
            // e a campainha sempre dispara com o app à frente. Em 2º plano o Android pode recusar; a repetição tenta de novo.
            context.startService(service)
        } catch (e: RuntimeException) {
            // Sem serviço: o som já está tocando pelo processo.
        }
    }

    override fun test(): Unit = tone.test()

    override fun quiet(): Unit = tone.quiet()

    override fun stop() {
        OngoingCall.silence = null
        tone.stop()
        context.stopService(service)
    }
}
