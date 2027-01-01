package io.github.takeshinishikawa.comunicador

import android.app.Application

class ComunicadorApp : Application() {
    /**
     * Do processo, não da Activity: girar ou reabrir a tela não recria câmera, voz nem campainha. Só a [MainActivity] o usa, e só ela
     * o monta: o processo da [GuardActivity], ou um aberto só para o serviço da campainha, não tem nada disto.
     */
    val graph: AppGraph by lazy { AppGraph(this) }
}
