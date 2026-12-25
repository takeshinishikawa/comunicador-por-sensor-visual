package io.github.takeshinishikawa.comunicador

import android.app.Application

class ComunicadorApp : Application() {
    /** Do processo, não da Activity: girar ou reabrir a tela não recria câmera, voz nem campainha. */
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}
