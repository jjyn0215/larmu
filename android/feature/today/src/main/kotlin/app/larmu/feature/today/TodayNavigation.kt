package app.larmu.feature.today

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

/** The 오늘 destination (type-safe route). */
@Serializable
data object TodayRoute

/**
 * [onEdit]: open the editor for an alarm, or for a new one (null); [onReadiness]: open 울림 준비 (first: from a save's 울림 준비
 * 확인); [onAccount]: open 계정. The app's graph knows where those are.
 */
fun NavGraphBuilder.todayScreen(onEdit: (alarmId: String?) -> Unit, onReadiness: (first: Boolean) -> Unit, onAccount: () -> Unit) {
    composable<TodayRoute> { TodayScreen(onEdit = onEdit, onReadiness = onReadiness, onAccount = onAccount) }
}
