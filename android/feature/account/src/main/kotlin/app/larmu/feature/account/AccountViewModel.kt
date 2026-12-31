package app.larmu.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.larmu.core.data.account.AccountRepository
import app.larmu.core.data.account.IdTokenSource
import app.larmu.core.data.account.Session
import app.larmu.core.data.account.SignInRequest
import app.larmu.core.data.account.SignInResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the account screen shows. [notice]: one sign-in outcome to show once (consumed by [AccountViewModel.consume]). */
data class AccountUi(
    val session: Session?,
    val ended: String?,
    val busy: Boolean,
    val google: Boolean,
    val dev: Boolean,
    val notice: SignInResult?,
)

@HiltViewModel
class AccountViewModel @Inject constructor(private val accounts: AccountRepository) : ViewModel() {
    private val busy = MutableStateFlow(false)
    private val notice = MutableStateFlow<SignInResult?>(null)

    val ui: StateFlow<AccountUi> = combine(accounts.session, accounts.ended, busy, notice) { session, ended, busy, notice ->
        AccountUi(
            session = session,
            ended = ended,
            busy = busy,
            google = accounts.canSignIn(IdTokenSource.GOOGLE),
            dev = accounts.hasProvider(IdTokenSource.DEV) && accounts.canSignIn(IdTokenSource.DEV),
            notice = notice,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountUi(accounts.session.value, accounts.ended.value, false, false, false, null))

    fun signIn(request: SignInRequest) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                notice.value = accounts.signIn(request)
            } finally {
                busy.value = false
            }
        }
    }

    /** The notice was shown (after its snackbar, not before: leaving the screen meanwhile shows it again). */
    fun consume(shown: SignInResult) {
        if (notice.value === shown) notice.value = null
    }

    fun acknowledgeEnded() = accounts.acknowledgeEnded()
}
