package com.wellsey.needowt

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

/** Home screen widget: the list you last had open. Tap something to tick it off. */
class ListWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) { Store.init(ctx); refresh(ctx) }

    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != TICK) return super.onReceive(ctx, i)
        Store.init(ctx)
        val list = i.getStringExtra("list") ?: return
        val id = i.getStringExtra("id") ?: return
        val hold = goAsync()
        var held = true
        val let = { if (held) { held = false; hold.finish() } }
        Store.set(list, id, "done" to i.getBooleanExtra("done", true)) { let() }
        // Android gives a tap about ten seconds. Anything unsent by then goes later.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (held) { Jobs.sendLater(ctx.applicationContext); let() } }, 8_000)
    }

    companion object {
        private const val TICK = "com.wellsey.needowt.TICK"
        private const val FIXED = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ListWidget::class.java))
            if (ids.isNotEmpty()) mgr.updateAppWidget(ids, draw(ctx))
        }

        private fun draw(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_list)
            val l = Store.current
            val open = l?.open.orEmpty()
            v.setTextViewText(R.id.w_title, l?.name ?: "Need Owt?")
            v.setTextViewText(R.id.w_count, if (open.isEmpty()) "" else "${open.size}")
            v.setViewVisibility(R.id.w_count, if (open.isEmpty()) View.GONE else View.VISIBLE)
            v.setOnClickPendingIntent(R.id.w_top, PendingIntent.getActivity(ctx, 1, MainActivity.show(ctx, l?.id), FIXED))
            v.setOnClickPendingIntent(R.id.w_add, PendingIntent.getActivity(ctx, 2, MainActivity.show(ctx, l?.id, add = true), FIXED))
            v.setViewVisibility(R.id.w_add, if (l == null) View.GONE else View.VISIBLE)

            val rows = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(2)
            fun row(i: Item) {
                val r = RemoteViews(ctx.packageName, R.layout.widget_row)
                r.setTextViewText(R.id.w_name, if (i.qty.isEmpty()) i.name else "${i.name}  ·  ${i.qty}")
                r.setTextColor(R.id.w_name, ctx.getColor(if (i.done) R.color.w_sub else R.color.w_text))
                r.setImageViewResource(R.id.w_box, if (i.done) R.drawable.w_ticked else R.drawable.w_box)
                r.setContentDescription(R.id.w_box, if (i.done) "In the trolley" else "Not ticked")
                r.setOnClickFillInIntent(R.id.w_row, Intent().putExtra("list", l!!.id).putExtra("id", i.id).putExtra("done", !i.done))
                rows.addItem(i.id.hashCode().toLong(), r)
            }
            fun head(s: String) = rows.addItem(("#$s").hashCode().toLong(), RemoteViews(ctx.packageName, R.layout.widget_head).apply { setTextViewText(R.id.w_head, s) })
            if (l != null) {
                // Everything goes to the home screen in one parcel, so there's a limit on how much
                if (Store.prefs.sorted) {
                    var n = 0
                    for ((a, items) in l.byAisle(Store.aisles)) { if (n >= 100) break; head(a.name); items.take(100 - n).forEach { row(it); n++ } }
                } else open.take(100).forEach(::row)
                // Just ticked, in case it was the wrong one
                val just = l.done.filter { System.currentTimeMillis() - it.doneAt < 60 * 60_000 }.take(5)
                if (just.isNotEmpty()) { head("In the trolley"); just.forEach(::row) }
            }
            v.setRemoteAdapter(R.id.w_rows, rows.build())
            v.setEmptyView(R.id.w_rows, R.id.w_empty)
            v.setTextViewText(R.id.w_empty, if (l == null) "Open the app to join or start a list." else "Nothing to get. Tap + to add something.")
            v.setPendingIntentTemplate(R.id.w_rows, PendingIntent.getBroadcast(ctx, 3, Intent(ctx, ListWidget::class.java).setAction(TICK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE))
            return v
        }
    }
}
