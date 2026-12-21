package com.lateinlabs.chronoself.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import com.lateinlabs.chronoself.MainActivity
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.local.ChronoDatabase
import com.lateinlabs.chronoself.data.local.ServerConfigStore
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MonthWidgetProvider : AppWidgetProvider() {

  override fun onUpdate(
    context: Context,
    appWidgetManager: AppWidgetManager,
    appWidgetIds: IntArray,
  ) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val views = buildMonthViews(context)
        for (id in appWidgetIds) {
          appWidgetManager.updateAppWidget(id, views)
        }
      } finally {
        pending.finish()
      }
    }
  }

  private suspend fun buildMonthViews(context: Context): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_month)
    val today = DayKey.today()
    val monthDate = LocalDate.of(today.year, today.month + 1, 1)
    val monthLabel =
      "${monthDate.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${monthDate.year}"
    views.setTextViewText(R.id.widget_month_title, monthLabel)

    val openIntent = Intent(context, MainActivity::class.java)
    val openPending = PendingIntent.getActivity(
      context,
      7001,
      openIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    views.setOnClickPendingIntent(R.id.widget_month_root, openPending)

    val quickAddIntent = Intent(context, MainActivity::class.java).apply {
      putExtra(AgendaWidgetProvider.EXTRA_QUICK_ADD, true)
    }
    val addPending = PendingIntent.getActivity(
      context,
      7002,
      quickAddIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    views.setOnClickPendingIntent(R.id.widget_month_add, addPending)

    val store = ServerConfigStore(context)
    val active = store.activeAccountFlow.first()
    val events = ChronoDatabase.getInstance(context).calendarDao().getEventsSnapshot(active.id)
    val firstOfMonth = DayKey(today.year, today.month, 1)
    val gridStart = firstOfMonth.startOfWeek(Calendar.MONDAY)
    val occDays = CalendarRepository.expandOccurrences(events, gridStart, gridStart.plusDays(41))
      .map { it.occurrenceDay }
      .toSet()

    val sb = StringBuilder()
    sb.append("Mo   Tu   We   Th   Fr   Sa   Su\n")
    for (week in 0 until 6) {
      for (col in 0 until 7) {
        val d = gridStart.plusDays(week * 7 + col)
        val marker =
          when {
            d == today -> "[${d.day.toString().padStart(2, ' ')}]"
            d in occDays -> "${d.day.toString().padStart(2, ' ')}•"
            else -> "${d.day.toString().padStart(2, ' ')} "
          }
        sb.append(marker.padEnd(4, ' '))
        if (col < 6) sb.append(" ")
      }
      if (week < 5) sb.append("\n")
    }
    views.setTextViewText(R.id.widget_month_grid_text, sb.toString())
    val todayCount = occDays.count { it == today }
    views.setTextViewText(
      R.id.widget_month_footer,
      if (todayCount > 0) "Events scheduled today" else "Tap to view full calendar",
    )
    views.setTextColor(R.id.widget_month_title, Color.parseColor("#0B57D0"))
    return views
  }

  companion object {
    fun refreshAll(context: Context) {
      val manager = AppWidgetManager.getInstance(context)
      val ids = manager.getAppWidgetIds(ComponentName(context, MonthWidgetProvider::class.java))
      if (ids.isEmpty()) return
      val intent = Intent(context, MonthWidgetProvider::class.java).apply {
        action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
      }
      context.sendBroadcast(intent)
    }
  }
}
