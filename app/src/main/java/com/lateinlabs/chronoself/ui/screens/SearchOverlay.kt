package com.lateinlabs.chronoself.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DateFormatters
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.ui.SearchFilterState
import com.lateinlabs.chronoself.ui.theme.EventColorOption

@Composable
fun SearchOverlay(
  searchState: SearchFilterState,
  allEvents: List<EventEntity>,
  calendars: List<CalendarEntity>,
  onQueryChange: (String) -> Unit,
  onToggleType: (EventType) -> Unit,
  onToggleStarred: () -> Unit,
  onToggleCalendar: (String) -> Unit,
  onSelectEvent: (EventEntity) -> Unit,
  onClose: () -> Unit,
) {
  BackHandler(onBack = onClose)

  val filteredEvents =
    remember(allEvents, searchState) {
      val q = searchState.query.trim()
      allEvents.filter { ev ->
        val matchesQuery =
          q.isEmpty() ||
            ev.title.contains(q, ignoreCase = true) ||
            ev.description.contains(q, ignoreCase = true) ||
            ev.location.contains(q, ignoreCase = true)
        val matchesType =
          searchState.eventType == null || ev.resolvedEventType() == searchState.eventType
        val matchesStar = !searchState.starredOnly || ev.isStarred
        val matchesCal =
          searchState.calendarId == null || ev.calendarId == searchState.calendarId
        matchesQuery && matchesType && matchesStar && matchesCal
      }
    }

  Surface(
    color = MaterialTheme.colorScheme.background,
    modifier = Modifier.fillMaxSize().testTag("search_overlay"),
  ) {
    Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(onClick = onClose, modifier = Modifier.testTag("search_back_button")) {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.cd_back),
          )
        }
        TextField(
          value = searchState.query,
          onValueChange = onQueryChange,
          placeholder = { Text(stringResource(R.string.search_hint)) },
          singleLine = true,
          colors =
            TextFieldDefaults.colors(
              focusedContainerColor = Color.Transparent,
              unfocusedContainerColor = Color.Transparent,
              focusedIndicatorColor = Color.Transparent,
              unfocusedIndicatorColor = Color.Transparent,
            ),
          trailingIcon = {
            if (searchState.query.isNotEmpty()) {
              IconButton(onClick = { onQueryChange("") }) {
                Icon(imageVector = Icons.Filled.Close, contentDescription = "Clear search")
              }
            }
          },
          modifier = Modifier.weight(1f).testTag("search_input"),
        )
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      // Type, Starred & Calendar Filter Chips
      LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        item {
          FilterChip(
            selected = searchState.starredOnly,
            onClick = onToggleStarred,
            label = { Text("Starred") },
            leadingIcon = {
              Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
              )
            },
            modifier = Modifier.testTag("filter_starred_chip"),
          )
        }
        items(EventType.entries) { type ->
          FilterChip(
            selected = searchState.eventType == type,
            onClick = { onToggleType(type) },
            label = { Text(type.label) },
          )
        }
        items(calendars, key = { it.id }) { cal ->
          val dot = EventColorOption.fromKey(cal.colorKey).accent
          FilterChip(
            selected = searchState.calendarId == cal.id,
            onClick = { onToggleCalendar(cal.id) },
            label = { Text(cal.name) },
            leadingIcon = {
              Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(dot))
            },
          )
        }
      }

      if (filteredEvents.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(32.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.SearchOff,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(52.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
              text = stringResource(R.string.search_empty_title),
              style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = stringResource(R.string.search_empty_subtitle),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      } else {
        val isDark = isSystemInDarkTheme()
        LazyColumn(
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.fillMaxSize(),
        ) {
          items(filteredEvents, key = { it.id }) { ev ->
            val palette = EventColorOption.fromKey(ev.colorKey)
            val day = DayKey.fromEpochMillis(ev.startEpochMillis)
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = palette.containerColor(isDark),
              modifier =
                Modifier.fillMaxWidth()
                  .clip(RoundedCornerShape(14.dp))
                  .clickable { onSelectEvent(ev) },
            ) {
              Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Box(
                  modifier =
                    Modifier.width(4.dp).height(36.dp).clip(CircleShape).background(palette.accent)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = ev.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.onContainerColor(isDark),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text =
                      "${day.shortMonthDay()} • ${
                        DateFormatters.formatTimeRange(
                          ev.startEpochMillis,
                          ev.endEpochMillis,
                          ev.isAllDay,
                        )
                      }",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.onContainerColor(isDark).copy(alpha = 0.8f),
                  )
                }
                if (ev.isStarred) {
                  Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}
