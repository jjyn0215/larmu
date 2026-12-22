package app.larmu.feature.today

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

/** The 오늘 destination (type-safe route). */
@Serializable
data object TodayRoute

/** [onEdit]: open the editor for an alarm, or for a new one (null); the app's graph knows where that is. */
fun NavGraphBuilder.todayScreen(onEdit: (alarmId: String?) -> Unit) {
    composable<TodayRoute> { TodayScreen(onEdit = onEdit) }
}
