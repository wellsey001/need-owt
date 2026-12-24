package com.wellsey.needowt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Notifications for things other people add. */
object Alerts {
    private const val ADDED = "added"
    private const val SHOP = "shop"
    const val QUIET = "live"
    const val LIVE_ID = 1

    fun channels(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
        NotificationChannel(ADDED, "Things added", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "When someone adds to a list you share" },
        NotificationChannel(SHOP, "Someone's at the shop", NotificationManager.IMPORTANCE_HIGH).apply { description = "Your last chance to add something" },
        NotificationChannel(QUIET, "Instant alerts running", NotificationManager.IMPORTANCE_MIN).apply { description = "Android shows this while the app listens for changes"; setShowBadge(false) },
    ))

    fun show(ctx: Context, state: State, news: List<Pair<ShopList, List<Item>>>) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        channels(ctx)
        for ((list, added) in news) {
            // If the last alert is still sitting there, say everything since you last looked
            val prefs = ctx.getSharedPreferences("alerts", Context.MODE_PRIVATE)
            val id = list.id.hashCode()
            val before = if (nm.activeNotifications.any { it.id == id }) prefs.getStringSet(list.id, null).orEmpty() else emptySet()
            val all = list.open.filter { it.by != state.me.id && (it.id in before || added.any { a -> a.id == it.id }) }
            if (all.isEmpty()) continue
            prefs.edit().putStringSet(list.id, all.map { it.id }.toSet()).apply()
            val who = all.map { it.by }.distinct().map { p -> list.members.firstOrNull { it.id == p }?.name ?: "Someone" }
            val text = names(all.map { if (it.qty.isEmpty()) it.name else "${it.name} (${it.qty})" })
            nm.notify(id, Notification.Builder(ctx, ADDED)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(0xFFD92B2B.toInt())
                .setContentTitle("${names(who)} added to ${list.name}")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open(ctx, list.id))
                .setAutoCancel(true)
                .build())
        }
    }

    fun atShop(ctx: Context, l: ShopList) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val s = l.shopping ?: return
        if (!nm.areNotificationsEnabled()) return
        channels(ctx)
        val tap = PendingIntent.getActivity(ctx, ("add " + l.id).hashCode(), MainActivity.show(ctx, l.id, add = true), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(("shop " + l.id).hashCode(), Notification.Builder(ctx, SHOP).setSmallIcon(R.drawable.ic_notify).setColor(0xFFD92B2B.toInt())
            .setContentTitle("${l.who(s.by)} is at ${s.shop.ifEmpty { "the shop" }}").setContentText("Need owt? Add it to ${l.name} now.")
            .setContentIntent(tap).setAutoCancel(true)
            // No use once they've left
            .setTimeoutAfter((s.at + 2 * 3_600_000 - System.currentTimeMillis()).coerceAtLeast(60_000)).build())
    }

    /** "Milk, eggs and 3 more" */
    fun names(l: List<String>): String = when {
        l.size == 1 -> l[0]
        l.size <= 4 -> l.dropLast(1).joinToString(", ") + " and " + l.last()
        else -> l.take(3).joinToString(", ") + " and ${l.size - 3} more"
    }

    private fun open(ctx: Context, list: String?): PendingIntent = PendingIntent.getActivity(ctx, list.hashCode(),
        MainActivity.show(ctx, list), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun clear(ctx: Context, list: String) = ctx.getSystemService(NotificationManager::class.java).run { cancel(list.hashCode()); cancel("shop $list".hashCode()) }

    /** Whether the "instant alerts running" notification is still showing (its channel isn't turned off). */
    fun runningShown(ctx: Context): Boolean {
        channels(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        return nm.areNotificationsEnabled() && nm.getNotificationChannel(QUIET)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Android's page for just this notification, where it can be switched off. Instant alerts keep working. */
    fun hideRunningIntent(ctx: Context): Intent = Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, QUIET)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun running(ctx: Context): Notification {
        channels(ctx)
        val hide = PendingIntent.getActivity(ctx, 77, hideRunningIntent(ctx), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(ctx, QUIET).setSmallIcon(R.drawable.ic_notify).setColor(0xFFD92B2B.toInt())
            .setContentTitle(if (Store.prefs.instant) "Instant alerts are on" else "Listening while you shop").setContentText("Tap to hide this notification. Alerts keep working.")
            .setContentIntent(hide).setOngoing(true).build()
    }
}

/** Checks in the background, for when nothing keeps the app awake. */
object Jobs {
    private const val CHECK = 1
    private const val SEND = 2

    private fun job(ctx: Context, id: Int) = JobInfo.Builder(id, ComponentName(ctx, SyncJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
    private fun scheduler(ctx: Context) = ctx.getSystemService(JobScheduler::class.java)

    /** Every 15 minutes, which is as often as Android allows. */
    fun start(ctx: Context) {
        if (!Store.signedIn) return
        if (scheduler(ctx).getPendingJob(CHECK) == null) scheduler(ctx).schedule(job(ctx, CHECK).setPeriodic(15 * 60_000L).build())
        Listener.sync(ctx)
    }

    /** Sends changes made with no signal, once there is some. */
    fun sendLater(ctx: Context) { if (scheduler(ctx).getPendingJob(SEND) == null) scheduler(ctx).schedule(job(ctx, SEND).build()) }

    fun stop(ctx: Context) { scheduler(ctx).cancelAll(); Listener.sync(ctx) }
}

class SyncJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        Store.init(this)
        if (!Store.signedIn) return false
        Store.sync { Listener.sync(this); jobFinished(p, Store.unsent > 0) }
        return true
    }

    override fun onStopJob(p: JobParameters) = Store.unsent > 0
}

/** Instant alerts: stays connected in the background, which Android only allows with a small permanent notification. */
class Listener : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        Store.init(this)
        val n = Alerts.running(this)
        if (Build.VERSION.SDK_INT >= 34) startForeground(Alerts.LIVE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(Alerts.LIVE_ID, n)
        if (!on()) { stopSelf(); return START_NOT_STICKY }
        Live.want("service", true)
        return START_STICKY
    }

    override fun onDestroy() { Live.want("service", false); super.onDestroy() }

    companion object {
        private fun on() = Store.signedIn && (Store.prefs.alerts && Store.prefs.instant || Store.state?.myTrip != null)

        fun sync(ctx: Context) {
            val i = Intent(ctx, Listener::class.java)
            // Android can refuse to start it from the background. The 15-minute check still runs, and opening the app starts it.
            try { if (on()) ctx.startForegroundService(i) else ctx.stopService(i) } catch (e: IllegalStateException) { }
        }
    }
}

/** After a restart or an update. */
class Boot : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        Store.init(ctx)
        Jobs.start(ctx)
        ListWidget.refresh(ctx)
    }
}
