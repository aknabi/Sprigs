package messaging.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import messaging.client.*

/** Owned by one open session. Serialize transfers and recheck after waiting for a prefetch. */
internal class PhotoCache {
    private val transfers = Mutex()
    private val recent = object : LruCache<String, ByteArray>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size.coerceAtLeast(256 * 1024)
    }

    fun get(file: Attachment) = file.photoKey?.let { recent.get(it) }

    fun put(file: Attachment, bytes: ByteArray) {
        file.photoKey?.let { if (bytes.size == file.size) recent.put(it, bytes) }
    }

    suspend fun load(file: Attachment, transfer: suspend () -> ByteArray): ByteArray {
        requireNotNull(file.photoKey)
        return get(file) ?: transfers.withLock {
            get(file) ?: transfer().also { put(file, it) }
        }
    }
}

private class Incoming(val chat: String, val topic: String, val id: String, val file: Attachment)

@Composable
internal fun IncomingPhotos(vm: ClientModel, state: InboxView) {
    // Limit automatic work on a cold inbox. Visible rows fetch anything older on demand.
    val photos = remember(state) {
        state.chats.asSequence().filter { it.joined && !it.closed && !it.deliveryPaused }.flatMap { chat ->
            chat.topics.asSequence().flatMap { topic ->
                topic.posts.asReversed().asSequence().mapNotNull { post ->
                    val file = post.file
                    if (!post.mine && post.unread && !post.recalled && file?.photoKey != null)
                        Incoming(chat.id, topic.id, post.id, file)
                    else null
                }
            }
        }.take(4).toList()
    }
    LaunchedEffect(vm.profile, photos.map { it.file.photoKey }) {
        for (photo in photos) {
            ensureActive()
            try {
                vm.photo(photo.chat, photo.topic, photo.id, photo.file)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A visible row offers retry. A media outage must never block text sync.
            }
        }
    }
}

/** Decode the first frame only. Downsample before allocating pixels or applying orientation. */
internal fun photoBitmap(bytes: ByteArray, edge: Int): Bitmap? {
    if (bytes.size !in 1..LIMIT || edge !in 1..16000) return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    when (options.outMimeType) {
        "image/jpeg", "image/png", "image/webp", "image/gif", "image/heic", "image/heif",
        "image/avif" -> Unit
        else -> return null
    }
    val width = options.outWidth
    val height = options.outHeight
    if (width !in 1..16000 || height !in 1..16000 || width.toLong() * height > 64_000_000)
        return null
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (maxOf(width, height) > edge * options.inSampleSize) options.inSampleSize *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    val orientation = try {
        ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
    } catch (_: Exception) {
        1
    }
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
        else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

@Composable
internal fun InlinePhoto(
    name: String,
    active: Boolean,
    automatic: Boolean = true,
    cached: Boolean = false,
    open: (() -> Unit)? = null,
    load: suspend (automatic: Boolean) -> ByteArray,
) {
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var unsupported by remember { mutableStateOf(false) }
    var consumed by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(active, automatic, cached, retry) {
        if (!active || image != null || unsupported) return@LaunchedEffect
        val tapped = retry != consumed
        if (!automatic && !tapped && !cached) return@LaunchedEffect
        consumed = retry
        failed = false
        loading = true
        try {
            val bytes = load(!tapped)
            image = withContext(Dispatchers.Default) { photoBitmap(bytes, 640) }
            unsupported = image == null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
    Box(Modifier.size(208.dp, 156.dp), contentAlignment = Alignment.Center) {
        val bitmap = image
        when {
            bitmap != null -> Image(
                bitmap.asImageBitmap(), name,
                Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).then(
                    if (open == null) Modifier else Modifier.clickable(
                        enabled = active,
                        onClickLabel = stringResource(R.string.photo_open),
                        onClick = open,
                    )
                )
            )
            unsupported -> Text(stringResource(R.string.photo_unavailable))
            loading -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            failed || !automatic -> TextButton({ retry++ }, enabled = active) {
                Text(stringResource(if (failed) R.string.photo_retry else R.string.photo_download))
            }
        }
    }
}
