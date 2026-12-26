package io.github.takeshinishikawa.comunicador.wiring

/**
 * O app está à frente se alguma tela dele está. Quando uma Activity dá lugar a outra, o `onStop` da antiga pode chegar
 * depois do `onStart` da nova: um sim/não só desligaria a câmera com o app na frente.
 */
class VisibleScreens {
    private val visible = HashSet<Any>()

    /** @return se ainda há alguma à frente. Repetir a mesma notícia não muda nada. */
    fun update(screen: Any, appeared: Boolean): Boolean {
        if (appeared) visible += screen else visible -= screen
        return visible.isNotEmpty()
    }
}
