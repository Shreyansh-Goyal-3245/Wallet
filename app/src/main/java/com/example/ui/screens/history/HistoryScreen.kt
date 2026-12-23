package com.example.ui.screens.history

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.ActivityLog
import com.example.core.model.HistoryFilter
import com.example.diagnostics.DiagnosticEvent
import com.example.diagnostics.DiagnosticSeverity
import com.example.ui.components.LiquidGlassSegmentedControl
import com.example.ui.components.LiquidGlassSurface
import com.example.ui.components.PrimaryActionButton
import com.example.ui.components.SecondaryActionButton
import com.example.ui.components.WalletCanvas
import com.example.ui.screens.details.formatTimestamp
import com.example.ui.theme.WalletTheme

@Composable
fun HistoryScreen(
  uiState: HistoryUiState,
  onSelectSection: (HistorySection) -> Unit,
  onSelectFilter: (HistoryFilter) -> Unit,
  onClearHistory: () -> Unit,
  onClearDiagnostics: () -> Unit,
  onBuildDiagnosticReport: () -> String,
  modifier: Modifier = Modifier,
) {
  val colors = WalletTheme.colors
  val context = LocalContext.current
  var showClearDialog by rememberSaveable { mutableStateOf(false) }
  var showClearDiagnosticsDialog by rememberSaveable { mutableStateOf(false) }
  var diagnosticFeedback by remember { mutableStateOf<String?>(null) }

  WalletCanvas(modifier = modifier) {
    Column(
      modifier =
        Modifier.fillMaxSize()
          .widthIn(max = 600.dp)
          .align(Alignment.TopCenter),
    ) {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.history_title),
          style = MaterialTheme.typography.headlineMedium,
          color = colors.textPrimary,
          modifier = Modifier.semantics { heading() },
        )
        if (uiState.section == HistorySection.ACTIVITY && uiState.totalCount > 0) {
          TextButton(
            onClick = { showClearDialog = true },
            enabled = !uiState.isClearing,
            modifier = Modifier.testTag("history_clear_button"),
          ) {
            Text(stringResource(R.string.history_clear), color = colors.textSecondary)
          }
        } else if (uiState.section == HistorySection.DIAGNOSTICS &&
          uiState.diagnosticEvents.isNotEmpty()
        ) {
          TextButton(
            onClick = { showClearDiagnosticsDialog = true },
            modifier = Modifier.testTag("diagnostics_clear_button"),
          ) {
            Text(stringResource(R.string.history_clear), color = colors.textSecondary)
          }
        }
      }

      // Activity | Diagnostics switch
      val diagTabLabel =
        if (uiState.diagnosticIssueCount > 0) {
          "${stringResource(R.string.diagnostics_tab_label)} (${uiState.diagnosticIssueCount})"
        } else {
          stringResource(R.string.diagnostics_tab_label)
        }
      LiquidGlassSegmentedControl(
        options = listOf(stringResource(R.string.history_activity_tab_label), diagTabLabel),
        selectedIndex = if (uiState.section == HistorySection.ACTIVITY) 0 else 1,
        onSelect = { idx ->
          onSelectSection(if (idx == 0) HistorySection.ACTIVITY else HistorySection.DIAGNOSTICS)
        },
        optionTestTags = listOf("history_section_activity", "history_section_diagnostics"),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
      )

      if (uiState.section == HistorySection.ACTIVITY) {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .horizontalScroll(rememberScrollState())
              .padding(horizontal = 24.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          HistoryFilter.entries.forEach { filter ->
            val selected = filter == uiState.filter
            FilterChip(
              selected = selected,
              onClick = { onSelectFilter(filter) },
              label = { Text(filter.label) },
              colors =
                FilterChipDefaults.filterChipColors(
                  containerColor = colors.glassFillBottom.copy(alpha = 0.4f),
                  labelColor = colors.textSecondary,
                  selectedContainerColor = colors.primaryButtonBg,
                  selectedLabelColor = colors.primaryButtonFg,
                ),
              border = BorderStroke(1.dp, if (selected) colors.primaryButtonBg else colors.hairline),
              modifier = Modifier.heightIn(min = 48.dp).testTag("history_filter_${filter.name}"),
            )
          }
        }

        Spacer(modifier = Modifier.height(6.dp))
        HorizontalDivider(color = colors.hairline)

        when {
          uiState.totalCount == 0 -> {
            Column(
              modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp).padding(bottom = 112.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
            ) {
              Text(
                text = stringResource(R.string.history_empty_title),
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
              )
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = stringResource(R.string.history_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
              )
            }
          }

          uiState.events.isEmpty() -> {
            Column(
              modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp).padding(bottom = 112.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
            ) {
              Text(
                text = stringResource(R.string.history_filter_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textSecondary,
              )
              Spacer(modifier = Modifier.height(8.dp))
              TextButton(onClick = { onSelectFilter(HistoryFilter.ALL) }) {
                Text(stringResource(R.string.history_show_all), color = colors.textPrimary)
              }
            }
          }

          else -> {
            LazyColumn(
              modifier = Modifier.fillMaxSize().navigationBarsPadding().testTag("history_event_list"),
              contentPadding = PaddingValues(bottom = 112.dp),
            ) {
              itemsIndexed(uiState.events, key = { _, e -> e.id }) { idx, event ->
                HistoryRow(event = event)
                if (idx < uiState.events.lastIndex) {
                  HorizontalDivider(
                    color = colors.hairline,
                    modifier = Modifier.padding(horizontal = 24.dp),
                  )
                }
              }
            }
          }
        }
      } else {
        DiagnosticsSection(
          events = uiState.diagnosticEvents,
          feedbackMessage = diagnosticFeedback,
          onDismissFeedback = { diagnosticFeedback = null },
          onExport = {
            val report = onBuildDiagnosticReport()
            val shared =
              runCatching {
                  val sendIntent =
                    Intent(Intent.ACTION_SEND).apply {
                      type = "application/json"
                      putExtra(Intent.EXTRA_SUBJECT, "Wallet Diagnostic Report")
                      putExtra(Intent.EXTRA_TEXT, report)
                    }
                  context.startActivity(
                    Intent.createChooser(sendIntent, "Export Diagnostics")
                  )
                }
                .isSuccess
            diagnosticFeedback =
              if (shared) "Opening share sheet with sanitized JSON report."
              else "Could not open share sheet. Use Copy instead."
          },
          onCopy = {
            val report = onBuildDiagnosticReport()
            val clipboard =
              context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Wallet Diagnostics", report))
            diagnosticFeedback = "Sanitized diagnostic report copied."
          },
          onClearRequest = { showClearDiagnosticsDialog = true },
        )
      }
    }
  }

  if (showClearDialog) {
    AlertDialog(
      onDismissRequest = { showClearDialog = false },
      containerColor = colors.surfaceElevated,
      titleContentColor = colors.textPrimary,
      textContentColor = colors.textSecondary,
      title = { Text(stringResource(R.string.history_clear_title)) },
      text = { Text(stringResource(R.string.history_clear_body)) },
      confirmButton = {
        TextButton(
          onClick = {
            showClearDialog = false
            onClearHistory()
          },
          modifier = Modifier.testTag("confirm_clear_history_button"),
        ) {
          Text(stringResource(R.string.history_clear), color = colors.statusError)
        }
      },
      dismissButton = {
        TextButton(onClick = { showClearDialog = false }) {
          Text(stringResource(R.string.action_cancel), color = colors.textPrimary)
        }
      },
    )
  }

  if (showClearDiagnosticsDialog) {
    AlertDialog(
      onDismissRequest = { showClearDiagnosticsDialog = false },
      containerColor = colors.surfaceElevated,
      titleContentColor = colors.textPrimary,
      textContentColor = colors.textSecondary,
      title = { Text(stringResource(R.string.diagnostics_clear_title)) },
      text = { Text(stringResource(R.string.diagnostics_clear_body)) },
      confirmButton = {
        TextButton(
          onClick = {
            showClearDiagnosticsDialog = false
            onClearDiagnostics()
            diagnosticFeedback = "Diagnostic history cleared."
          },
          modifier = Modifier.testTag("confirm_clear_diagnostics_button"),
        ) {
          Text(stringResource(R.string.history_clear), color = colors.statusError)
        }
      },
      dismissButton = {
        TextButton(onClick = { showClearDiagnosticsDialog = false }) {
          Text(stringResource(R.string.action_cancel), color = colors.textPrimary)
        }
      },
    )
  }
}

@Composable
private fun DiagnosticsSection(
  events: List<DiagnosticEvent>,
  feedbackMessage: String?,
  onDismissFeedback: () -> Unit,
  onExport: () -> Unit,
  onCopy: () -> Unit,
  onClearRequest: () -> Unit,
) {
  val colors = WalletTheme.colors

  LazyColumn(
    modifier = Modifier.fillMaxSize().navigationBarsPadding().testTag("diagnostics_event_list"),
    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 112.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item(key = "diagnostics_controls") {
      LiquidGlassSurface(cornerRadius = 20.dp, elevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Text(
            text = stringResource(R.string.diagnostics_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            PrimaryActionButton(
              text = stringResource(R.string.diagnostics_export),
              leadingIcon = Icons.Rounded.Share,
              onClick = onExport,
              modifier = Modifier.weight(1f).testTag("diagnostics_export_button"),
            )
            SecondaryActionButton(
              text = stringResource(R.string.diagnostics_copy),
              leadingIcon = Icons.Rounded.ContentCopy,
              onClick = onCopy,
              modifier = Modifier.weight(1f).testTag("diagnostics_copy_button"),
            )
          }
          if (events.isNotEmpty()) {
            SecondaryActionButton(
              text = stringResource(R.string.diagnostics_clear_action),
              leadingIcon = Icons.Rounded.DeleteOutline,
              onClick = onClearRequest,
              tint = colors.statusError,
              modifier = Modifier.fillMaxWidth().testTag("diagnostics_clear_inline_button"),
            )
          }
        }
      }
    }

    if (!feedbackMessage.isNullOrBlank()) {
      item(key = "diagnostics_feedback") {
        LiquidGlassSurface(cornerRadius = 16.dp, elevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = feedbackMessage,
              style = MaterialTheme.typography.bodySmall,
              color = colors.textPrimary,
              modifier = Modifier.weight(1f).testTag("diagnostics_feedback_text"),
            )
            TextButton(onClick = onDismissFeedback) {
              Text(stringResource(R.string.action_close), color = colors.textSecondary)
            }
          }
        }
      }
    }

    if (events.isEmpty()) {
      item(key = "diagnostics_empty") {
        Column(
          modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 20.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = stringResource(R.string.diagnostics_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
          )
          Text(
            text = stringResource(R.string.diagnostics_empty_body),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
          )
        }
      }
    } else {
      items(events, key = { it.id }) { event ->
        DiagnosticEventCard(event = event)
      }
    }
  }
}

@Composable
private fun DiagnosticEventCard(event: DiagnosticEvent) {
  val colors = WalletTheme.colors
  var expanded by rememberSaveable(event.id) { mutableStateOf(false) }

  val severityColor =
    when (event.severity) {
      DiagnosticSeverity.INFO -> colors.statusPositive
      DiagnosticSeverity.WARNING -> colors.statusWarning
      DiagnosticSeverity.ERROR -> colors.statusError
      DiagnosticSeverity.CRITICAL -> colors.statusError
    }

  LiquidGlassSurface(
    cornerRadius = 18.dp,
    elevation = 4.dp,
    modifier =
      Modifier.fillMaxWidth()
        .clickable { expanded = !expanded }
        .testTag("diagnostic_event_${event.errorCode}"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Box(
          modifier =
            Modifier.clip(RoundedCornerShape(8.dp))
              .background(severityColor.copy(alpha = 0.16f))
              .border(0.8.dp, severityColor.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
              .padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
          Text(
            text = event.severity.label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = severityColor,
          )
        }
        Text(
          text = event.errorCode,
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
          color = colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Icon(
          imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
          contentDescription = null,
          tint = colors.textSecondary,
          modifier = Modifier.size(18.dp),
        )
      }

      Text(
        text = event.description,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textPrimary,
      )

      Text(
        text = "${event.component} · ${event.operation} · ${formatTimestamp(event.timestampMs)}",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )

      if (expanded) {
        HorizontalDivider(color = colors.hairline)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          DiagnosticMetaLine("Event ID", event.id)
          DiagnosticMetaLine("Retry safe", if (event.retrySafe) "Yes" else "No")
          if (event.previousState != null || event.newState != null) {
            DiagnosticMetaLine(
              "State",
              "${event.previousState ?: "—"} → ${event.newState ?: "—"}",
            )
          }
          event.connectionState?.let { DiagnosticMetaLine("Connection state", it) }
          event.deviceState?.let { DiagnosticMetaLine("Device state", it) }
          event.exceptionDetails?.let {
            Text(
              text = "Exception: $it",
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
              color = colors.textSecondary,
            )
          }
          event.stackTrace?.let {
            Text(
              text = it,
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
              color = colors.textSecondary.copy(alpha = 0.85f),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DiagnosticMetaLine(label: String, value: String) {
  val colors = WalletTheme.colors
  Text(
    text = "$label: $value",
    style = MaterialTheme.typography.labelSmall,
    color = colors.textSecondary,
  )
}

@Composable
private fun HistoryRow(event: ActivityLog) {
  val colors = WalletTheme.colors

  Column(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Text(
      text = event.deviceNameSnapshot,
      style = MaterialTheme.typography.titleSmall,
      color = colors.textPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text = event.summary,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
    )
    Text(
      text = formatTimestamp(event.timestamp),
      style = MaterialTheme.typography.labelSmall,
      color = colors.textSecondary.copy(alpha = 0.72f),
    )
  }
}
