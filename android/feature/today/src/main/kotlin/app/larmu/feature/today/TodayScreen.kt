package app.larmu.feature.today

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.core.designsystem.theme.LarmuTheme
import app.larmu.core.designsystem.R as DesignR

@Composable
internal fun TodayScreen(viewModel: TodayViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    TodayScreen(state)
}

@Composable
internal fun TodayScreen(state: TodayUiState, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(modifier = Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
            when (state) {
                TodayUiState.Empty -> Text(stringResource(DesignR.string.today_title), style = MaterialTheme.typography.headlineMedium)
            }
        }
    }
}

@Preview
@Composable
private fun TodayScreenPreview() {
    LarmuTheme { TodayScreen(TodayUiState.Empty) }
}
