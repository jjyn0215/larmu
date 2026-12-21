package app.larmu.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import app.larmu.feature.today.TodayRoute
import app.larmu.feature.today.todayScreen

/** The app's navigation graph: each feature adds its type-safe destinations (`NavGraphBuilder.<feature>Screen()`). */
@Composable
fun LarmuNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    NavHost(navController = navController, startDestination = TodayRoute, modifier = modifier) {
        todayScreen()
    }
}
