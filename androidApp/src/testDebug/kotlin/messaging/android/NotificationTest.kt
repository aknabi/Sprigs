package messaging.android

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import messaging.client.DeliveryDecision
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en")
class NotificationTest {
    @Test
    fun genericTimerCanBeStoppedFromLauncherWithoutOpeningTheInbox() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        org.robolectric.Shadows.shadowOf(context.applicationContext as android.app.Application)
            .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val mgr = context.getSystemService(NotificationManager::class.java)
        Delivery.prefs(context).edit().putBoolean("delivery", true).apply()
        Delivery.foreground = false
        mgr.cancelAll()
        Delivery.notify(context, DeliveryDecision(0) { 0 })
        assertTrue(mgr.activeNotifications.isEmpty())
        Delivery.notify(context, DeliveryDecision(2) { 0 })
        Delivery.notify(context, DeliveryDecision(0) { 60000 })
        val temporary = mgr.activeNotifications.single { it.id == 301 }.notification
        assertEquals(0, temporary.number)
        assertFalse(mgr.getNotificationChannel("temporary").canShowBadge())
        assertEquals(Notification.VISIBILITY_SECRET, temporary.visibility)
        assertEquals(60000L, temporary.timeoutAfter)
        assertEquals("New messages", temporary.extras.getString(Notification.EXTRA_TEXT))
        assertTrue(temporary.flags and Notification.FLAG_LOCAL_ONLY != 0)
        val before = Delivery.prefs(context).getLong("alertEpoch", 0)
        Robolectric.buildActivity(EndAlertsActivity::class.java).create()
        assertTrue(Delivery.prefs(context).getLong("alertEpoch", 0) > before)
        assertEquals(2, mgr.activeNotifications.single().notification.number)
        Delivery.endAll(context)
        Delivery.foreground = true
        Delivery.notify(context, DeliveryDecision(0) { 1000 })
        assertEquals(300, mgr.activeNotifications.single().id)
        Delivery.foreground = false
        mgr.cancelAll()
    }
}
