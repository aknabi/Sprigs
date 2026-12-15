package messaging.android

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.*

class FirebaseWake : FirebaseMessagingService() {
    override fun onNewToken(token: String) = Push.token(this, "fcm", token)

    override fun onMessageReceived(message: RemoteMessage) {
        if (Push.choice(this) == "fcm" && message.data["wake"] == "1") Delivery.wake(this)
    }

    override fun onDeletedMessages() {
        if (Push.choice(this) == "fcm") Delivery.wake(this)
    }
}

internal object FirebaseSupport {
    fun available(c: Context) = FirebaseApp.getApps(c).isNotEmpty()

    fun start(c: Context) {
        if (!available(c)) return
        val service = FirebaseMessaging.getInstance()
        service.isAutoInitEnabled = true
        service.token
            .addOnSuccessListener { Push.token(c, "fcm", it) }
            .addOnFailureListener { Push.failed(c, "fcm") }
    }

    fun stop(c: Context) {
        if (!available(c)) return
        FirebaseMessaging.getInstance().apply {
            isAutoInitEnabled = false
            deleteToken()
        }
    }
}
