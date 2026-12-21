package app.larmu.feature.today

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

/** The 오늘 destination (type-safe route). */
@Serializable
data object TodayRoute

fun NavGraphBuilder.todayScreen() {
    composable<TodayRoute> { TodayScreen() }
}
