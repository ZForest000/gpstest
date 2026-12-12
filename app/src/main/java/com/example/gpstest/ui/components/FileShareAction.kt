package com.example.gpstest.ui.components

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.example.gpstest.data.local.FileShareResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Ties one pending file share to the lifetime of its screen. */
internal class FileShareAction(
    private val scope: CoroutineScope,
    private val showFailure: (FileShareResult) -> Unit,
) {
    var busy by mutableStateOf(false)
        private set

    fun launch(block: suspend () -> FileShareResult) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val result = block()
                if (result != FileShareResult.SHARED) showFailure(result)
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun rememberFileShareAction(
    failureMessage: String,
    noDataMessage: String = failureMessage,
): FileShareAction {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val latestFailureMessage by rememberUpdatedState(failureMessage)
    val latestNoDataMessage by rememberUpdatedState(noDataMessage)
    return remember(scope, context) {
        FileShareAction(scope) { result ->
            val message = if (result == FileShareResult.NO_DATA) latestNoDataMessage else latestFailureMessage
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}
