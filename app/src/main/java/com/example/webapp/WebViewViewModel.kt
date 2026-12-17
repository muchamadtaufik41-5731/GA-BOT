package com.example.webapp

import android.webkit.JsPromptResult
import android.webkit.JsResult
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class WebError(
  val isOffline: Boolean,
  val description: String,
  val failingUrl: String,
)

sealed interface JsDialogState {
  val message: String

  data class Alert(
    override val message: String,
    val result: JsResult,
  ) : JsDialogState

  data class Confirm(
    override val message: String,
    val result: JsResult,
  ) : JsDialogState

  data class Prompt(
    override val message: String,
    val defaultValue: String,
    val result: JsPromptResult,
  ) : JsDialogState
}

data class WebViewUiState(
  val progress: Int = 0,
  val isInitialLoading: Boolean = true,
  val canGoBack: Boolean = false,
  val pageTitle: String = "",
  val currentUrl: String = WebAppConfig.INITIAL_URL,
  val error: WebError? = null,
  val jsDialog: JsDialogState? = null,
  val snackbarMessage: String? = null,
)

class WebViewViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(WebViewUiState())
  val uiState: StateFlow<WebViewUiState> = _uiState.asStateFlow()

  private var hasMainFrameError = false

  fun onPageStarted(url: String?, canGoBack: Boolean) {
    hasMainFrameError = false
    _uiState.update {
      it.copy(
        currentUrl = url ?: it.currentUrl,
        canGoBack = canGoBack,
        error = null,
      )
    }
  }

  fun onProgressChanged(newProgress: Int) {
    _uiState.update { state ->
      val initialDone = !state.isInitialLoading || newProgress >= 85
      state.copy(
        progress = newProgress.coerceIn(0, 100),
        isInitialLoading = !initialDone,
      )
    }
  }

  fun onPageFinished(url: String?, title: String?, canGoBack: Boolean) {
    _uiState.update { state ->
      state.copy(
        currentUrl = url ?: state.currentUrl,
        pageTitle = title.orEmpty(),
        canGoBack = canGoBack,
        progress = 100,
        isInitialLoading = if (hasMainFrameError) state.isInitialLoading else false,
      )
    }
  }

  fun onTitleReceived(title: String?) {
    if (!title.isNullOrBlank()) {
      _uiState.update { it.copy(pageTitle = title) }
    }
  }

  fun onNavigationStateChanged(canGoBack: Boolean) {
    _uiState.update { it.copy(canGoBack = canGoBack) }
  }

  fun onMainFrameError(isOffline: Boolean, description: String, failingUrl: String) {
    hasMainFrameError = true
    _uiState.update {
      it.copy(
        isInitialLoading = false,
        progress = 100,
        error = WebError(
          isOffline = isOffline,
          description = description,
          failingUrl = failingUrl,
        ),
      )
    }
  }

  fun clearErrorForRetry() {
    hasMainFrameError = false
    _uiState.update {
      it.copy(
        error = null,
        progress = 10,
      )
    }
  }

  fun showJsDialog(dialog: JsDialogState) {
    dismissCurrentJsDialog()
    _uiState.update { it.copy(jsDialog = dialog) }
  }

  fun confirmJsDialog(promptInput: String? = null) {
    val dialog = _uiState.value.jsDialog ?: return
    when (dialog) {
      is JsDialogState.Alert -> dialog.result.confirm()
      is JsDialogState.Confirm -> dialog.result.confirm()
      is JsDialogState.Prompt -> dialog.result.confirm(promptInput ?: dialog.defaultValue)
    }
    _uiState.update { it.copy(jsDialog = null) }
  }

  fun cancelJsDialog() {
    dismissCurrentJsDialog()
    _uiState.update { it.copy(jsDialog = null) }
  }

  fun showMessage(message: String) {
    _uiState.update { it.copy(snackbarMessage = message) }
  }

  fun consumeMessage() {
    _uiState.update { it.copy(snackbarMessage = null) }
  }

  private fun dismissCurrentJsDialog() {
    when (val dialog = _uiState.value.jsDialog) {
      is JsDialogState.Alert -> dialog.result.cancel()
      is JsDialogState.Confirm -> dialog.result.cancel()
      is JsDialogState.Prompt -> dialog.result.cancel()
      null -> Unit
    }
  }

  override fun onCleared() {
    dismissCurrentJsDialog()
    super.onCleared()
  }
}
