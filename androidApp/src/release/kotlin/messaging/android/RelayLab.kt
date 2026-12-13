package messaging.android

import androidx.compose.runtime.Composable

@Composable
internal fun WithRelayLab(content: @Composable ((() -> Unit)?) -> Unit) = content(null)
