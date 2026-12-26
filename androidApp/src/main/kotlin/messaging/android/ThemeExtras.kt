package messaging.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import messaging.client.*

internal val citrus = Color(0xFFF87832)
internal val ink = Color(0xFF24190E)
internal val shape = RoundedCornerShape(14.dp)

internal fun Context.copyLabel(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))
}

@Composable
internal fun Avatar(
    name: String,
    size: Int = 44,
    photo: String = "",
    onClick: (() -> Unit)? = null,
) {
    val image = if (photo.isEmpty()) null else rememberPhoto(photo)
    Surface(
        Modifier.size(size.dp)
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)),
        shape = CircleShape,
        color = citrus,
        contentColor = ink,
    ) {
        Box(contentAlignment = Alignment.Center) {
            // Decorative. The name beside it says who it is.
            if (image != null)
                Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text(
                initials(name),
                fontSize = (size * .36).sp,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
internal fun Brand(large: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Image(painterResource(R.drawable.mark), null, Modifier.size(if (large) 48.dp else 34.dp))
        Text(
            stringResource(R.string.product_name),
            fontSize = if (large) 41.sp else 29.sp,
            fontFamily = FontFamily.Serif,
            letterSpacing = (-.8).sp,
        )
    }
}

@Composable
internal fun Title(text: String) {
    Text(
        text,
        fontFamily = FontFamily.Serif,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-.6).sp,
    )
}

@Composable
internal fun Small(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .74f),
    )
}

@Composable
internal fun Section(label: Int) {
    Text(
        stringResource(label).uppercase(),
        Modifier.padding(top = 20.dp, bottom = 8.dp),
        fontSize = 11.sp,
        letterSpacing = 1.5.sp,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
internal fun Primary(label: Int, enabled: Boolean = true, action: () -> Unit) {
    Button(
        action,
        enabled = enabled,
        shape = shape,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        colors = ButtonDefaults.buttonColors(containerColor = citrus, contentColor = ink),
    ) {
        Text(stringResource(label), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
}

@Composable
internal fun Secondary(label: Int, enabled: Boolean = true, action: () -> Unit) {
    OutlinedButton(
        action,
        enabled = enabled,
        shape = shape,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
    ) {
        Text(stringResource(label), fontSize = 16.sp)
    }
}

@Composable
internal fun Option(label: Int, warn: Boolean = false, action: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = action).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(label),
            Modifier.weight(1f),
            color = if (warn) MaterialTheme.colorScheme.error else LocalContentColor.current,
        )
        Icon(
            painterResource(R.drawable.arrow),
            null,
            Modifier.size(18.dp),
            tint = LocalContentColor.current.copy(alpha = .5f),
        )
    }
}

@Composable
internal fun BackButton(vm: ClientModel) {
    val back = stringResource(R.string.go_back)
    TextButton(
        vm::back,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.width(48.dp).semantics { contentDescription = back },
    ) {
        Text("‹", fontSize = 36.sp, lineHeight = 38.sp)
    }
}

@Composable
internal fun Header(vm: ClientModel, title: String, buttons: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(vm)
        Text(
            title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        buttons()
    }
}

@Composable
internal fun ScrollForm(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
internal fun ErrorLine(vm: ClientModel) {
    if (vm.error != 0)
        Text(
            stringResource(vm.error),
            Modifier.fillMaxWidth().clickable { vm.error = 0 }.padding(8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
}

@Composable internal fun Topic.label() = if (id == MAIN) stringResource(R.string.main) else title
