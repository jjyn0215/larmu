package app.larmu.feature.today

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/** R0 placeholder: the state the screen will show (alarms of the day) arrives with :core:data in R2. */
@HiltViewModel
class TodayViewModel @Inject constructor() : ViewModel() {
    private val state = MutableStateFlow<TodayUiState>(TodayUiState.Empty)
    val uiState: StateFlow<TodayUiState> = state.asStateFlow()
}

sealed interface TodayUiState {
    data object Empty : TodayUiState
}
