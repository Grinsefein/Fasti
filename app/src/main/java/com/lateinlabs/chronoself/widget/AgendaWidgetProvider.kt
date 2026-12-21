package com.lateinlabs.chronoself.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.lateinlabs.chronoself.MainActivity
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.model.DayKey
import java.text.SimpleDateFormat
import java.util.Locale

class AgendaWidgetProvider : AppWidgetProvider() {

  override fun onUpdate(
    context: Context,
    appWidgetManager: AppWidgetManager,
    appWidgetIds: IntArray,
  ) {
    for (widgetId in appWidgetIds) {
      updateWidget(context, appWidgetManager, widgetId)
    }
  }

  override fun onReceive(context: Context, intent: Intent) {
    super.onReceive(context, intent)
    if (intent.action == ACTION_REFRESH) {
      refreshAll(context)
    }
  }

  companion object {
    const val ACTION_REFRESH = "com.lateinlabs.chronoself.widget.ACTION_REFRESH_AGENDA"
    const val EXTRA_QUICK_ADD = "extra_quick_add_event"

    fun refreshAll(context: Context) {
      val manager = AppWidgetManager.getInstance(context)
      val component = ComponentName(context, AgendaWidgetProvider::class.java)
      val ids = manager.getAppWidgetIds(component)
      if (ids.isNotEmpty()) {
        manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_event_list)
        for (id in ids) {
          updateWidget(context, manager, id)
        }
      }
    }

    private fun updateWidget(
      context: Context,
      appWidgetManager: AppWidgetManager,
      appWidgetId: Int,
    ) {
      val views = RemoteViews(context.packageName, R.layout.widget_agenda)
      val today = DayKey.today()
      val headerFmt = SimpleDateFormat("EEE, MMM d", Locale.getDefault())
      views.setTextViewText(R.id.widget_date_title, headerFmt.format(today.toCalendar().time))

      val openAppIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
      val openPending =
        PendingIntent.getActivity(
          context,
          1001,
          openAppIntent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      views.setOnClickPendingIntent(R.id.widget_header, openPending)

      val addIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_QUICK_ADD, true)
      }
      val addPending =
        PendingIntent.getActivity(
          context,
          1002,
          addIntent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      views.setOnClickPendingIntent(R.id.widget_add_button, addPending)

      val refreshIntent = Intent(context, AgendaWidgetProvider::class.java).apply {
        action = ACTION_REFRESH
      }
      val refreshPending =
        PendingIntent.getBroadcast(
          context,
          1003,
          refreshIntent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      views.setOnClickPendingIntent(R.id.widget_refresh_button, refreshPending)

      val serviceIntent = Intent(context, AgendaWidgetService::class.java).apply {
        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
      }
      views.setRemoteAdapter(R.id.widget_event_list, serviceIntent)
      views.setEmptyView(R.id.widget_event_list, R.id.widget_empty_view)

      val itemTemplate = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
      val itemPending =
        PendingIntent.getActivity(
          context,
          1004,
          itemTemplate,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
      views.setPendingIntentTemplate(R.id.widget_event_list, itemPending)

      appWidgetManager.updateAppWidget(appWidgetId, views)
    }
  }
}
