package app.larmu.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import app.larmu.feature.account.AccountRoute
import app.larmu.feature.account.accountScreen
import app.larmu.feature.edit.EditRoute
import app.larmu.feature.edit.editScreen
import app.larmu.feature.readiness.ReadinessRoute
import app.larmu.feature.readiness.readinessScreen
import app.larmu.feature.today.TodayRoute
import app.larmu.feature.today.todayScreen

/** The app's navigation graph: each feature adds its type-safe destinations (`NavGraphBuilder.<feature>Screen()`). */
@Composable
fun LarmuNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    NavHost(navController = navController, startDestination = TodayRoute, modifier = modifier) {
        todayScreen(
            onEdit = { alarmId -> navController.navigate(EditRoute(alarmId)) },
            onReadiness = { first -> navController.navigate(ReadinessRoute(first)) },
            onAccount = { navController.navigate(AccountRoute) },
        )
        editScreen(onDone = {
            // Once: a save and a back press may both finish the editor.
            if (navController.currentDestination?.hasRoute<EditRoute>() == true) navController.popBackStack()
        })
        readinessScreen(onBack = {
            if (navController.currentDestination?.hasRoute<ReadinessRoute>() == true) navController.popBackStack()
        })
        accountScreen(onBack = {
            if (navController.currentDestination?.hasRoute<AccountRoute>() == true) navController.popBackStack()
        })
    }
}
