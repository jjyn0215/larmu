package app.larmu.feature.account

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

/** 계정. */
@Serializable
data object AccountRoute

/** [onBack]: closed; the app's graph goes back. */
fun NavGraphBuilder.accountScreen(onBack: () -> Unit) {
    composable<AccountRoute> { AccountScreen(onBack = onBack) }
}
