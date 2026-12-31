package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.runtime.Composable

/** Os campos de [content] pedem ao teclado do celular que não aprenda o que é digitado: é da vida da pessoa. O teclado pode não obedecer. */
@Composable
internal expect fun KeyboardThatDoesNotLearn(content: @Composable () -> Unit)
