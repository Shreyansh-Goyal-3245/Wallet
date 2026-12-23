package com.example.ui.screens.history

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.ActivityLog
import com.example.core.model.EventType
import com.example.core.model.HistoryFilter
import com.example.data.repository.WalletRepository
import com.example.diagnostics.BluetoothCapabilitiesSnapshot
import com.example.diagnostics.DiagnosticEvent
import com.example.diagnostics.DiagnosticSeverity
import com.example.diagnostics.DiagnosticsEnvironmentInfo
import com.example.diagnostics.DiagnosticsManager
import com.example.diagnostics.DiagnosticsRecorder
import com.example.diagnostics.NoOpDiagnosticsRecorder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

enum class HistorySection {
  ACTIVITY,
  DIAGNOSTICS,
}

data class HistoryUiState(
  val section: HistorySection = HistorySection.ACTIVITY,
  val filter: HistoryFilter = HistoryFilter.ALL,
  val events: List<ActivityLog> = emptyList(),
  val totalCount: Int = 0,
  val diagnosticEvents: List<DiagnosticEvent> = emptyList(),
  val diagnosticIssueCount: Int = 0,
  val isClearing: Boolean = false,
)

class HistoryViewModel(
  private val repository: WalletRepository,
  private val savedStateHandle: SavedStateHandle,
  private val diagnostics: DiagnosticsRecorder = NoOpDiagnosticsRecorder,
  private val capabilitiesProvider: () -> BluetoothCapabilitiesSnapshot = {
    BluetoothCapabilitiesSnapshot()
  },
  private val hidHistoryProvider: () -> List<String> = { emptyList() },
) : ViewModel() {

  private val clearMutex = Mutex()
  private val selectedSection =
    MutableStateFlow(
      runCatching {
          savedStateHandle.get<String>(KEY_SECTION)?.let(HistorySection::valueOf)
        }
        .getOrNull() ?: HistorySection.ACTIVITY
    )
  private val selectedFilter =
    MutableStateFlow(
      runCatching {
          savedStateHandle.get<String>(KEY_FILTER)?.let(HistoryFilter::valueOf)
        }
        .getOrNull() ?: HistoryFilter.ALL
    )
  private val isClearing = MutableStateFlow(false)

  val uiState: StateFlow<HistoryUiState> =
    combine(
        repository.activityEventsFlow,
        diagnostics.events,
        selectedSection,
        selectedFilter,
        isClearing,
      ) { events, diagEvents, section, filter, clearing ->
        val filtered =
          when (filter) {
            HistoryFilter.ALL -> events
            HistoryFilter.DEVICES ->
              events.filter {
                it.eventType in
                  setOf(
                    EventType.DEVICE_CREATED,
                    EventType.DEVICE_EDITED,
                    EventType.DEVICE_REORDERED,
                    EventType.DEVICE_REMOVED,
                    EventType.HISTORY_CLEARED,
                    EventType.DATA_RESET,
                  )
              }
            HistoryFilter.PAIRING ->
              events.filter {
                it.eventType in
                  setOf(
                    EventType.PAIRING_STARTED,
                    EventType.PAIRING_COMPLETED,
                    EventType.PAIRING_FAILED,
                    EventType.PAIRING_CANCELLED,
                  )
              }
            HistoryFilter.AUTH ->
              events.filter {
                it.eventType in
                  setOf(
                    EventType.AUTH_ATTEMPTED,
                    EventType.AUTH_SUCCEEDED,
                    EventType.AUTH_FAILED,
                    EventType.AUTH_CANCELLED,
                  )
              }
          }
        val issueCount =
          diagEvents.count {
            it.severity in
              setOf(
                DiagnosticSeverity.WARNING,
                DiagnosticSeverity.ERROR,
                DiagnosticSeverity.CRITICAL,
              )
          }
        HistoryUiState(
          section = section,
          filter = filter,
          events = filtered,
          totalCount = events.size,
          diagnosticEvents = diagEvents,
          diagnosticIssueCount = issueCount,
          isClearing = clearing,
        )
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue =
          HistoryUiState(
            section = selectedSection.value,
            filter = selectedFilter.value,
          ),
      )

  fun setSection(section: HistorySection) {
    savedStateHandle[KEY_SECTION] = section.name
    selectedSection.value = section
  }

  fun setFilter(filter: HistoryFilter) {
    savedStateHandle[KEY_FILTER] = filter.name
    selectedFilter.value = filter
  }

  fun clearHistoryOnly() {
    if (!clearMutex.tryLock()) return
    viewModelScope.launch {
      isClearing.value = true
      try {
        repository.clearHistoryOnly()
      } finally {
        isClearing.value = false
        clearMutex.unlock()
      }
    }
  }

  fun clearDiagnostics() {
    diagnostics.clear()
  }

  fun buildDiagnosticReportJson(
    customEnvironment: DiagnosticsEnvironmentInfo? = null,
  ): String {
    val env =
      customEnvironment
        ?: DiagnosticsManager.buildDefaultEnvironmentInfo(
          capabilities = capabilitiesProvider(),
          hidHistory = hidHistoryProvider(),
        )
    return diagnostics.exportJsonReport(env)
  }

  companion object {
    private const val KEY_FILTER = "history_filter"
    private const val KEY_SECTION = "history_section"
  }
}
