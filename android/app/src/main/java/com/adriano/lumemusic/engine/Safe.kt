package com.adriano.lumemusic.engine

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * Rede de segurança contra crashes: exceção solta em coroutine de UI/serviço fecha o app no Android.
 * Este handler vai nos escopos singleton (SupervisorJob), então um erro numa tarefa só derruba aquela tarefa.
 * (Cancelamento nunca chega aqui: CancellationException é tratada pelo próprio kotlinx.coroutines.)
 */
val LumeCoroutineHandler: CoroutineExceptionHandler = CoroutineExceptionHandler { _, e ->
    try { Log.w("Lume", "Erro em segundo plano (ignorado): $e", e) } catch (_: Throwable) {}
}

/** Executa [block]; qualquer erro (menos cancelamento) vira [default]. Use em chamadas de rede/JSON dentro de coroutines de UI. */
suspend inline fun <T> safely(default: T, block: () -> T): T =
    try { block() } catch (e: CancellationException) { throw e } catch (e: Throwable) { default }

/** Executa [block] engolindo qualquer erro (menos cancelamento): para blocos inteiros de LaunchedEffect / scope.launch da UI. */
suspend inline fun guarded(block: () -> Unit) {
    try { block() } catch (e: CancellationException) { throw e } catch (e: Throwable) { try { Log.w("Lume", "Erro ignorado: $e") } catch (_: Throwable) {} }
}
