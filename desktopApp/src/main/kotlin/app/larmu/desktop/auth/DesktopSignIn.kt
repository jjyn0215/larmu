package app.larmu.desktop.auth

import app.larmu.desktop.net.DesktopNetwork
import app.larmu.net.SignIn
import app.larmu.ui.platform.AccountSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The desktop's sign-in (plan §5, §5.1): a window with the QR first (a signed-in phone approves) and "Google로 로그인" below it (the
 * browser path, for someone without the phone app; only in a build configured for it, [googleAvailable]). A QR sign-in then says whose account it is, with "내 계정이 아니에요" to leave
 * at once (the reverse phishing case: someone else's phone signed this PC in).
 */
class DesktopSignIn(private val network: DesktopNetwork, val qr: QrSignIn) {
    sealed interface Screen {
        data object Closed : Screen
        data object Choosing : Screen
        /** Signed in with the QR: [account] to check, kept until the person closes it. */
        data class SignedIn(val account: AccountSummary) : Screen
    }

    private val screen = MutableStateFlow<Screen>(Screen.Closed)
    val screens: StateFlow<Screen> = screen.asStateFlow()

    private enum class Choice { GOOGLE, CLOSE }
    @Volatile private var decision: CompletableDeferred<Choice>? = null

    /** Whether "Google로 로그인" is offered: a build without its configuration shows the QR alone. */
    val googleAvailable: Boolean get() = network.googleAvailable

    fun google() { if (googleAvailable) decision?.complete(Choice.GOOGLE) }

    /** The window's close button: while choosing, no sign-in; after a QR sign-in, just the window. */
    fun close() {
        decision?.complete(Choice.CLOSE)
        if (screen.value is Screen.SignedIn) screen.value = Screen.Closed
    }

    /** "내 계정이 아니에요": the account that just came ends here at once. */
    fun notMine() {
        screen.value = Screen.Closed
        network.scope.launch { network.account.signOut() }
    }

    /** What AccountPort.signIn waits for. */
    suspend fun signIn(): SignIn = coroutineScope {
        val choice = CompletableDeferred<Choice>().also { decision = it }
        screen.value = Screen.Choosing
        qr.visible.value = true
        val pairing = async { qr.run() }
        try {
            kotlinx.coroutines.selects.select<SignIn> {
                pairing.onAwait { login ->
                    val done = network.account.signInWithPairing(login)
                    screen.value = (done as? SignIn.Done)?.session?.let { Screen.SignedIn(AccountSummary(it.userId, it.displayName, it.maskedEmail)) } ?: Screen.Closed
                    done
                }
                choice.onAwait { c ->
                    pairing.cancel()
                    screen.value = Screen.Closed
                    if (c == Choice.GOOGLE) network.account.signIn(null) else SignIn.Cancelled
                }
            }
        } finally {
            decision = null
            pairing.cancel()
            if (screen.value == Screen.Choosing) screen.value = Screen.Closed
        }
    }
}
