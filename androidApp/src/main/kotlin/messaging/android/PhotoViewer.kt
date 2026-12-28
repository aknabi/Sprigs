package messaging.android

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PhotoViewer(vm: ClientModel, name: String, bytes: ByteArray, close: () -> Unit) {
    val save = rememberFileSaver(vm, name, bytes)
    var unavailable by remember(bytes) { mutableStateOf(false) }
    val image by produceState<Bitmap?>(null, bytes) {
        value = withContext(Dispatchers.Default) {
            try {
                photoBitmap(bytes, 2048)
            } catch (_: RuntimeException) {
                null
            }
        }
        unavailable = value == null
    }
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = SecureFlagPolicy.SecureOn,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(close) { Text(stringResource(R.string.close)) }
                    TextButton(save, enabled = !vm.busy) { Text(stringResource(R.string.save_file)) }
                }
                ErrorLine(vm)
                val picture = image
                if (picture == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (unavailable) Text(stringResource(R.string.photo_unavailable))
                        else CircularProgressIndicator()
                    }
                } else ZoomablePhoto(name, picture)
            }
        }
    }
}

@Composable
private fun ColumnScope.ZoomablePhoto(name: String, picture: Bitmap) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var position by remember { mutableStateOf(Offset.Zero) }
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val transform = rememberTransformableState { scale, pan, _ ->
        zoom = (zoom * scale).coerceIn(1f, 5f)
        val fit = minOf(
            bounds.width.toFloat() / picture.width,
            bounds.height.toFloat() / picture.height,
        )
        val x = ((picture.width * fit * zoom - bounds.width) / 2f).coerceAtLeast(0f)
        val y = ((picture.height * fit * zoom - bounds.height) / 2f).coerceAtLeast(0f)
        position = Offset(
            (position.x + pan.x).coerceIn(-x, x),
            (position.y + pan.y).coerceIn(-y, y),
        )
    }
    Box(
        Modifier.fillMaxWidth().weight(1f).clipToBounds()
            .onSizeChanged {
                bounds = it
                position = Offset.Zero
            }
            .transformable(transform)
    ) {
        Image(
            picture.asImageBitmap(),
            name,
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = position.x
                translationY = position.y
            },
        )
    }
    TextButton(
        {
            zoom = if (zoom == 1f) 2f else 1f
            position = Offset.Zero
        },
        Modifier.align(Alignment.CenterHorizontally),
    ) {
        Text(stringResource(if (zoom == 1f) R.string.photo_zoom else R.string.photo_fit))
    }
}
