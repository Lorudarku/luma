package dev.okami.luma.security

/**
 * Decide si Luma pide la autenticación del sistema sin esperar al botón «Desbloquear».
 *
 * Se pide una sola vez por cada entrada a la app: cancelar o fallar deja el botón para reintentar, sin
 * repetir el aviso. No autentica ni abre la bóveda. Vive en [VaultSessionManager] para que girar la pantalla
 * no vuelva a mostrar un aviso ya cancelado.
 */
class AutomaticUnlock {
    private var pending = true

    /** Indica si toca pedirla: queda pendiente, Luma está bloqueada sin error y no hay otra petición en curso. */
    fun isDue(status: VaultStatus, authenticating: Boolean): Boolean =
        pending && !authenticating && status == VaultStatus.LOCKED

    /** Da por gastada la petición de esta entrada, tanto si la inició Luma como si fue el botón. */
    fun consume() { pending = false }

    /**
     * Prepara la siguiente entrada cuando la pantalla deja de verse.
     *
     * Entradas: si solo se recrea por un giro y si había una petición en curso. Un giro no cuenta como salir,
     * salvo con el aviso abierto: la pantalla nueva debe volver a pedirlo para recibir su resultado.
     */
    fun onStop(changingConfigurations: Boolean, authenticating: Boolean) {
        if (!changingConfigurations || authenticating) pending = true
    }
}
