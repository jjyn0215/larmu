package app.larmu.feature.edit

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

/** The editor of an alarm ([alarmId]) or of a new one (null). */
@Serializable
data class EditRoute(val alarmId: String? = null)

/** [onDone]: saved, deleted or left; the app's graph goes back. */
fun NavGraphBuilder.editScreen(onDone: () -> Unit) {
    composable<EditRoute> { EditScreen(onDone = onDone) }
}
