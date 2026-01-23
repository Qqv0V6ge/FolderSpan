package app.filemanager.ui.components.loading

import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.ui.tooling.preview.Preview

@Preview
@Composable
fun LoadingBase(loadingText: String = "加载中...") {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {},
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(50.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(text = loadingText)
    }
}
