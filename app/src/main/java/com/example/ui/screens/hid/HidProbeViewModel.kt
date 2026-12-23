package com.example.ui.screens.hid

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.hid.HidKeyboardPort
import com.example.hid.HidKeymap
import com.example.hid.HidProbeSnapshot
import com.example.hid.HidSendResult
import com.example.hid.HidSpecialKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * ViewModel for the Milestone 1 safe Bluetooth Classic HID hardware probe.
 *
 * Strictly credential-free: only allows harmless test text (<= 32 ASCII chars) or single keys.
 */
class HidProbeViewModel(
  private val hidPort: HidKeyboardPort,
) : ViewModel() {

  private val actionMutex = Mutex()

  val probeSnapshot: StateFlow<HidProbeSnapshot> =
    hidPort.snapshot.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = hidPort.snapshot.value,
    )

  private val _customTestText = MutableStateFlow("")
  val customTestText: StateFlow<String> = _customTestText.asStateFlow()

  private val _customTextError = MutableStateFlow<String?>(null)
  val customTextError: StateFlow<String?> = _customTextError.asStateFlow()

  private val _feedbackMessage = MutableStateFlow<String?>(null)
  val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

  private val _isSending = MutableStateFlow(false)
  val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

  init {
    hidPort.refreshEnvironment()
  }

  fun requiredPermissions(): Array<String> = hidPort.requiredRuntimePermissions()

  fun refreshEnvironment() {
    hidPort.refreshEnvironment()
  }

  fun startProbe() {
    _feedbackMessage.value = null
    hidPort.startProbe()
  }

  fun stopProbe() {
    _feedbackMessage.value = null
    hidPort.stopProbe()
  }

  fun connectHost(address: String) {
    _feedbackMessage.value = null
    val result = hidPort.connectToBondedHost(address)
    result.onFailure { err ->
      _feedbackMessage.value = err.message ?: "Could not connect to bonded host."
    }
  }

  fun disconnectHost() {
    _feedbackMessage.value = null
    val result = hidPort.disconnectHost()
    result.onFailure { err ->
      _feedbackMessage.value = err.message ?: "Could not disconnect."
    }
  }

  fun onCustomTestTextChange(value: String) {
    val clipped = value.take(HidKeymap.MAX_TEST_TEXT_LENGTH)
    _customTestText.value = clipped
    _customTextError.value =
      if (clipped.isEmpty()) {
        null
      } else {
        (HidKeymap.encodeTestText(clipped) as? HidKeymap.EncodeResult.Invalid)?.reason
      }
  }

  fun sendPresetTestText() {
    dispatchText(HidKeymap.PRESET_TEST_TEXT)
  }

  fun sendCustomTestText() {
    val text = _customTestText.value
    when (val encoded = HidKeymap.encodeTestText(text)) {
      is HidKeymap.EncodeResult.Invalid -> {
        _customTextError.value = encoded.reason
      }
      is HidKeymap.EncodeResult.Ready -> {
        _customTextError.value = null
        dispatchText(text)
      }
    }
  }

  fun sendSpecialKey(key: HidSpecialKey) {
    if (!actionMutex.tryLock()) return
    viewModelScope.launch {
      _isSending.value = true
      _feedbackMessage.value = null
      try {
        when (val result = hidPort.sendSingleKey(key)) {
          is HidSendResult.InputSent -> _feedbackMessage.value = result.summary
          is HidSendResult.Failed -> _feedbackMessage.value = result.reason
        }
      } finally {
        _isSending.value = false
        actionMutex.unlock()
      }
    }
  }

  fun clearFeedback() {
    _feedbackMessage.value = null
  }

  private fun dispatchText(text: String) {
    if (!actionMutex.tryLock()) return
    viewModelScope.launch {
      _isSending.value = true
      _feedbackMessage.value = null
      try {
        when (val result = hidPort.sendHarmlessText(text)) {
          is HidSendResult.InputSent -> _feedbackMessage.value = result.summary
          is HidSendResult.Failed -> _feedbackMessage.value = result.reason
        }
      } finally {
        _isSending.value = false
        actionMutex.unlock()
      }
    }
  }
}
