package io.github.takeshinishikawa.comunicador.communication

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.port.KeyStep
import io.github.takeshinishikawa.comunicador.core.port.Keyboard
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.EmptyCoroutineContext

/** Previsor novo, com o dicionário de verdade. */
internal fun loadedPredictor(): WordPredictor = WordPredictor().apply { loadNow() }

internal fun WordPredictor.loadNow(): Unit = runBlocking { load(EmptyCoroutineContext) }

/** @property path os lados olhados, em ordem. */
internal class Reached(val selections: Int, val step: KeyStep, val path: List<Direction>)

/**
 * Tudo que dá para escolher **só com o olhar** sem mudar o texto antes: id do item → menor número de seleções. Segue as regiões
 * do próprio teclado, sem conhecer os níveis.
 */
internal fun reachable(from: Keyboard): Map<String, Reached> {
    val found = LinkedHashMap<String, Reached>()
    val seen = hashSetOf(from.regions)
    var frontier = listOf(from to emptyList<Direction>())
    while (frontier.isNotEmpty()) {
        frontier = frontier.flatMap { (keyboard, path) ->
            keyboard.regions.mapNotNull { region ->
                val step = checkNotNull(keyboard.choose(region.direction)) { "${region.direction} à mostra e sem função" }
                val here = path + region.direction
                val item = region.items.singleOrNull()?.id
                if (item != null && item !in found) found[item] = Reached(here.size, step, here)
                // Aceitar a palavra digitada não muda o texto, mas já é outra situação.
                val same = step.command == null && step.keyboard.text == keyboard.text && item?.startsWith(GroupedKeyboard.WORD) != true
                (step.keyboard to here).takeIf { same && seen.add(step.keyboard.regions) }
            }
        }
    }
    return found
}

internal fun Keyboard.type(letters: String): Keyboard = letters.fold(this) { keyboard, letter -> keyboard.tap(GroupedKeyboard.KEY + letter) }

internal fun Keyboard.accept(word: String): Keyboard = tap(GroupedKeyboard.WORD + word)

internal fun Keyboard.tap(id: String): Keyboard = checkNotNull(touch(id)) { "item sem função" }.keyboard

internal fun Keyboard.look(vararg sides: Direction): Keyboard = sides.fold(this) { keyboard, side -> checkNotNull(keyboard.choose(side)).keyboard }

internal fun Keyboard.labels(direction: Direction): List<String> = regions.firstOrNull { it.direction == direction }?.items.orEmpty().map { it.label }
