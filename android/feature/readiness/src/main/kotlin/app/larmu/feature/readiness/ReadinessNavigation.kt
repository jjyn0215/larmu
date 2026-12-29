package app.larmu.feature.readiness

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import kotlinx.serialization.Serializable

/** 울림 준비; [first]: opened from a save's 울림 준비 확인 (`ready.firstTitle`). */
@Serializable
data class ReadinessRoute(val first: Boolean = false)

/** [onBack]: closed; the app's graph goes back. */
fun NavGraphBuilder.readinessScreen(onBack: () -> Unit) {
    composable<ReadinessRoute> { entry -> ReadinessScreen(first = entry.toRoute<ReadinessRoute>().first, onBack = onBack) }
}
