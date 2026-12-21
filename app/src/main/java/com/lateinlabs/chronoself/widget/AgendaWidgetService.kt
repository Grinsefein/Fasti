package com.lateinlabs.chronoself.widget

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.compose.ui.graphics.toArgb
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.local.ChronoDatabase
import com.lateinlabs.chronoself.data.local.ServerConfigStore
import com.lateinlabs.chronoself.data.model.DateFormatters
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.notifications.ReminderReceiver
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import com.lateinlabs.chronoself.data.repository.EventOccurrence
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class AgendaWidgetService : RemoteViewsService() {
  override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
    AgendaRemoteViewsFactory(applicationContext)
}

private class AgendaRemoteViewsFactory(
  private val context: Context,
) : RemoteViewsService.RemoteViewsFactory {

  private var items: List<EventOccurrence> = emptyList()

  override fun onCreate() {}

  override fun onDataSetChanged() {
    runBlocking {
      val store = ServerConfigStore(context)
      val active = store.activeAccountFlow.first()
      val dao = ChronoDatabase.getInstance(context).calendarDao()
      val visibleCalIds = dao.getCalendarsSnapshot(active.id).filter { it.isVisible }.map { it.id }.toSet()
      val events = dao.getEventsSnapshot(active.id).filter { it.calendarId in visibleCalIds && !it.isCompleted }
      val today = DayKey.today()
      items = CalendarRepository.expandOccurrences(events, today, today.plusDays(7)).take(12)
    }
  }

  override fun onDestroy() {
    items = emptyList()
  }

  override fun getCount(): Int = items.size

  override fun getViewAt(position: Int): RemoteViews {
    val occ = items[position]
    val ev = occ.event
    val views = RemoteViews(context.packageName, R.layout.widget_agenda_item)
    views.setTextViewText(R.id.widget_item_title, ev.title)
    val today = DayKey.today()
    val dayPrefix =
      when {
        occ.occurrenceDay == today -> "Today"
        occ.occurrenceDay == today.plusDays(1) -> "Tomorrow"
        else -> occ.occurrenceDay.shortMonthDay()
      }
    val timeText = DateFormatters.formatTimeRange(occ.startEpochMillis, occ.endEpochMillis, ev.isAllDay, ev.timeZoneId)
    val subtitle =
      buildString {
        append("$dayPrefix • $timeText")
        if (ev.location.isNotBlank()) append(" • ${ev.location}")
      }
    views.setTextViewText(R.id.widget_item_subtitle, subtitle)
    views.setInt(R.id.widget_item_accent, "setBackgroundColor", EventColorOption.fromKey(ev.colorKey).accent.toArgb())

    val fillIn = Intent().apply {
      putExtra(ReminderReceiver.EXTRA_OPEN_EVENT_ID, ev.id)
    }
    views.setOnClickFillInIntent(R.id.widget_item_root, fillIn)
    return views
  }

  override fun getLoadingView(): RemoteViews? = null

  override fun getViewTypeCount(): Int = 1

  override fun getItemId(position: Int): Long = items[position].hashCode().toLong()

  override fun hasStableIds(): Boolean = false
}
