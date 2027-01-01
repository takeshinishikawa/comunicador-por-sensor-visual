package io.github.takeshinishikawa.comunicador

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import io.github.takeshinishikawa.comunicador.safety.AttentionSound
import io.github.takeshinishikawa.comunicador.safety.ReopenBrake
import io.github.takeshinishikawa.comunicador.safety.openReopenBrake
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A tela-vigia, que é o ícone do app: fica embaixo da [MainActivity], na mesma tarefa e **em processo próprio** (`:guard`). Quando o
 * processo do app morre com a tela à vista, seja qual for o motivo, o Android mostra a de baixo, e ela abre a principal de novo. É
 * tela à vista abrindo outra: não pede permissão nenhuma.
 *
 * Nada do app é montado neste processo: nem [ComunicadorApp.graph], nem câmera, voz ou o disco do app, só o arquivo do freio. Transparente, só aparece quando o
 * [ReopenBrake] segura: o texto grande e o som chamam quem cuida, e o toque tenta de novo.
 */
class GuardActivity : Activity() {
    private lateinit var brake: ReopenBrake

    /** Refeita pela principal que esta conta já tinha aberto: abrir de novo não é outra queda. */
    private var counted = false

    /** Até quando chamar quem cuida; `null` = o freio está solto. */
    private var callUntil: Long? = null
    private var calling: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        brake = openReopenBrake(this)
        counted = savedInstanceState == null && intent.getBooleanExtra(COUNTED, false)
    }

    /** Também vem de a tela apagar e acender: parada, só o toque a solta. */
    override fun onResume() {
        super.onResume()
        when {
            callUntil != null -> call()
            counted -> {
                counted = false
                open()
            }
            brake.mayOpen(SystemClock.elapsedRealtime()) -> open()
            else -> stopHere()
        }
    }

    override fun onPause() {
        calling?.cancel()
        super.onPause()
    }

    private fun open() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    private fun stopHere() {
        callUntil = SystemClock.elapsedRealtime() + CALL_MILLIS
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(
            TextView(this).apply {
                text = STOPPED
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.BLACK)
                fitsSystemWindows = true
                // Cabe inteiro em pé, deitado e com a letra do celular no máximo.
                setAutoSizeTextTypeUniformWithConfiguration(16, 48, 2, TypedValue.COMPLEX_UNIT_DIP)
                setOnClickListener { tryAgain() }
            },
        )
        call()
    }

    private fun call() {
        val until = callUntil ?: return
        calling?.cancel()
        calling = CoroutineScope(Dispatchers.Main).launch {
            while (SystemClock.elapsedRealtime() < until) {
                AttentionSound(onAlarm = true).play() // no canal da campainha: a mídia pode estar sem som
                delay(CALL_EVERY_MILLIS)
            }
        }
    }

    private fun tryAgain() {
        calling?.cancel()
        callUntil = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(View(this)) // transparente de novo: na próxima volta o texto não pode piscar
        brake.release()
        brake.mayOpen(SystemClock.elapsedRealtime()) // esta abertura já conta
        open()
    }

    internal companion object {
        const val STOPPED = "O comunicador parou de funcionar. Toque aqui para tentar de novo."
        const val CALL_EVERY_MILLIS = 30_000L
        const val CALL_MILLIS = 10 * 60_000L
        private const val COUNTED = "contada"

        /**
         * Põe a vigia embaixo, e ela abre a principal de novo. Solto, a tarefa é refeita. Com o app fixado na tela, o Android recusa refazê-la:
         * a vigia entra por cima da principal, que se encerra em seguida.
         *
         * @param counted a vigia que se perdeu já tinha contado esta abertura.
         * @param pinned o app está fixado na tela.
         */
        fun restore(context: Context, counted: Boolean, pinned: Boolean): Intent = Intent(context, GuardActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION or if (pinned) 0 else Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra(COUNTED, counted)
    }
}
