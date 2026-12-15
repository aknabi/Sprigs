package messaging.android

import android.content.Context

// The default build contains no Google messaging SDK.
class FirebaseWake : android.app.Service() {
    override fun onBind(intent: android.content.Intent?) = null
}

internal object FirebaseSupport {
    fun available(c: Context) = false

    fun start(c: Context) {}

    fun stop(c: Context) {}
}
