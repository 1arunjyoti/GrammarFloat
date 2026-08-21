package app.grammarfloat.pro.ui.main

sealed class MainScreenUiState {
    data object Loading : MainScreenUiState()
    data class Success(val items: List<String>) : MainScreenUiState()
}
