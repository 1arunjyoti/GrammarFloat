package app.grammarfloat.pro.ui.main

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun MainScreen(items: List<String>) {
    Column(modifier = Modifier.padding(16.dp)) {
        items.forEach { item ->
            Text(text = "Hello $item!")
        }
    }
}
