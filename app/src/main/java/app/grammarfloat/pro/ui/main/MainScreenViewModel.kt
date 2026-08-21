package app.grammarfloat.pro.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.grammarfloat.pro.data.DataRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

class MainScreenViewModel(
    repository: DataRepository,
) : ViewModel() {

    val uiState: StateFlow<MainScreenUiState> = repository.data
        .map<List<String>, MainScreenUiState> { items ->
            MainScreenUiState.Success(items)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000),
            initialValue = MainScreenUiState.Loading,
        )
}
