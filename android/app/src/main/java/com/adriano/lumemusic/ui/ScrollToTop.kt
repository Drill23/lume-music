package com.adriano.lumemusic.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import com.adriano.lumemusic.data.AppTab

/**
 * "Casinha": cada tela rolável principal registra DUAS coisas: "estou no topo?" e "role para o topo" (animado).
 * O registro é fornecido pela RootScreen (CompositionLocal) e cada tela vive num "espaço" = aba + profundidade na pilha
 * (0 = raiz da aba, 1.. = telas empilhadas), então a casinha sempre fala com a tela que está visível agora.
 */
data class ScrollSlot(val tab: AppTab, val depth: Int)

class ScrollTopTarget(val isAtTop: () -> Boolean, val scrollToTop: suspend (animated: Boolean) -> Unit)

class ScrollTopRegistry {
    private val map = HashMap<ScrollSlot, ScrollTopTarget>()
    fun register(slot: ScrollSlot, target: ScrollTopTarget) { map[slot] = target }
    /** Só remove se o registro ainda é o desta tela (uma tela nova no mesmo espaço pode já ter assumido). */
    fun unregister(slot: ScrollSlot, target: ScrollTopTarget) { if (map[slot] === target) map.remove(slot) }
    fun target(slot: ScrollSlot): ScrollTopTarget? = map[slot]
    /** Telas sem rolagem registrada contam como "no topo". */
    fun isAtTop(slot: ScrollSlot): Boolean = map[slot]?.isAtTop?.invoke() ?: true
}

val LocalScrollTopRegistry = staticCompositionLocalOf<ScrollTopRegistry?> { null }
val LocalScrollSlot = staticCompositionLocalOf<ScrollSlot?> { null }

@Composable
private fun RegisterTarget(key: Any, target: ScrollTopTarget) {
    val registry = LocalScrollTopRegistry.current
    val slot = LocalScrollSlot.current
    if (registry == null || slot == null) return
    DisposableEffect(registry, slot, key) {
        registry.register(slot, target)
        onDispose { registry.unregister(slot, target) }
    }
}

@Composable
fun RegisterScrollTop(state: LazyListState) {
    val target = androidx.compose.runtime.remember(state) {
        ScrollTopTarget(
            { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0 },
            { animated -> if (animated) smoothTop(state.firstVisibleItemIndex, { state.scrollToItem(it) }, { state.animateScrollToItem(0) }) else state.scrollToItem(0) },
        )
    }
    RegisterTarget(state, target)
}

@Composable
fun RegisterScrollTop(state: LazyGridState) {
    val target = androidx.compose.runtime.remember(state) {
        ScrollTopTarget(
            { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0 },
            { animated -> if (animated) smoothTop(state.firstVisibleItemIndex, { state.scrollToItem(it) }, { state.animateScrollToItem(0) }) else state.scrollToItem(0) },
        )
    }
    RegisterTarget(state, target)
}

@Composable
fun RegisterScrollTop(state: ScrollState) {
    val target = androidx.compose.runtime.remember(state) {
        ScrollTopTarget(
            { state.value == 0 },
            { animated ->
                if (animated) {
                    // Tela longa: pula para perto do topo e termina com uma animação curta e suave.
                    val near = 1600
                    if (state.value > near) state.scrollTo(near)
                    state.animateScrollTo(0, androidx.compose.animation.core.tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing))
                } else state.scrollTo(0)
            },
        )
    }
    RegisterTarget(state, target)
}

/** Atalhos: criam o estado de rolagem E o registram para a casinha. */
@Composable
fun rememberTopLazyListState(): LazyListState = rememberLazyListState().also { RegisterScrollTop(it) }

@Composable
fun rememberTopLazyGridState(): LazyGridState = rememberLazyGridState().also { RegisterScrollTop(it) }

@Composable
fun rememberTopScrollState(): ScrollState = rememberScrollState().also { RegisterScrollTop(it) }

/**
 * Subida "estilo Instagram": se a lista está longe do topo, pula na hora para perto (sem animar dezenas de itens,
 * que era o que deixava a subida travando) e anima só o último trecho até o topo.
 */
private suspend fun smoothTop(index: Int, jump: suspend (Int) -> Unit, animateToTop: suspend () -> Unit) {
    if (index > 4) jump(3)
    animateToTop()
}
