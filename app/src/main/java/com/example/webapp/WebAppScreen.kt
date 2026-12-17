package com.example.webapp

import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R

@Composable
fun WebAppScreen(
  viewModel: WebViewViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val snackbarHostState = remember { SnackbarHostState() }

  var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
  var pendingSafSave by remember { mutableStateOf<PendingSafSave?>(null) }
  var popupWebView by remember { mutableStateOf<WebView?>(null) }
  var popupTitle by remember { mutableStateOf("") }

  val singleFileLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      pendingFileCallback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
      pendingFileCallback = null
    }

  val multiFileLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      pendingFileCallback?.onReceiveValue(
        if (uris.isNotEmpty()) uris.toTypedArray() else null
      )
      pendingFileCallback = null
    }

  val safCreateDocumentLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
      val saveRequest = pendingSafSave
      pendingSafSave = null
      if (uri != null && saveRequest != null) {
        try {
          context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(saveRequest.bytes)
          }
          viewModel.showMessage(context.getString(R.string.download_saved, saveRequest.fileName))
        } catch (_: Exception) {
          viewModel.showMessage(context.getString(R.string.download_failed))
        }
      }
    }

  val closePopup: () -> Unit = remember {
    {
      popupWebView?.let { popup ->
        (popup.parent as? ViewGroup)?.removeView(popup)
        popup.stopLoading()
        popup.destroy()
      }
      popupWebView = null
      popupTitle = ""
    }
  }

  val mainWebView = remember {
    val callbacks =
      WebViewCallbacks(
        onPageStarted = { url, canGoBack -> viewModel.onPageStarted(url, canGoBack) },
        onProgressChanged = { progress -> viewModel.onProgressChanged(progress) },
        onPageFinished = { url, title, canGoBack ->
          viewModel.onPageFinished(url, title, canGoBack)
        },
        onTitleReceived = { title -> viewModel.onTitleReceived(title) },
        onNavigationStateChanged = { canGoBack ->
          viewModel.onNavigationStateChanged(canGoBack)
        },
        onMainFrameError = { isOffline, description, failingUrl ->
          viewModel.onMainFrameError(isOffline, description, failingUrl)
        },
        onShowFileChooser = { callback, params ->
          pendingFileCallback?.onReceiveValue(null)
          pendingFileCallback = callback
          val mimeTypes = WebAppConfig.resolveMimeTypes(params?.acceptTypes)
          val isMultiple =
            params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
          try {
            if (isMultiple) {
              multiFileLauncher.launch(mimeTypes)
            } else {
              singleFileLauncher.launch(mimeTypes)
            }
            true
          } catch (_: Exception) {
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = null
            false
          }
        },
        onJsDialog = { dialog -> viewModel.showJsDialog(dialog) },
        onOpenPopup = { createdPopup ->
          popupWebView?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
            existing.destroy()
          }
          popupTitle = context.getString(R.string.popup_title)
          popupWebView = createdPopup
        },
        onClosePopup = { closePopup() },
        onPopupTitleChanged = { title ->
          if (title.isNotBlank()) popupTitle = title
        },
        onMessage = { message -> viewModel.showMessage(message) },
        onRequestSafSave = { request ->
          pendingSafSave = request
          safCreateDocumentLauncher.launch(request.fileName)
        },
      )

    createConfiguredWebView(context, callbacks, isPopup = false).apply {
      loadUrl(WebAppConfig.INITIAL_URL)
    }
  }

  LaunchedEffect(uiState.snackbarMessage) {
    val msg = uiState.snackbarMessage ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(msg)
    viewModel.consumeMessage()
  }

  DisposableEffect(lifecycleOwner, mainWebView) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> {
          mainWebView.onResume()
          popupWebView?.onResume()
        }
        Lifecycle.Event.ON_PAUSE -> {
          CookieManager.getInstance().flush()
          mainWebView.onPause()
          popupWebView?.onPause()
        }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      pendingFileCallback?.onReceiveValue(null)
      pendingFileCallback = null
      closePopup()
      (mainWebView.parent as? ViewGroup)?.removeView(mainWebView)
      mainWebView.stopLoading()
      mainWebView.destroy()
    }
  }

  BackHandler(enabled = popupWebView != null || uiState.canGoBack) {
    val activePopup = popupWebView
    if (activePopup != null) {
      if (activePopup.canGoBack()) {
        activePopup.goBack()
      } else {
        closePopup()
      }
    } else if (mainWebView.canGoBack()) {
      mainWebView.goBack()
      viewModel.onNavigationStateChanged(mainWebView.canGoBack())
    }
  }

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    contentWindowInsets = WindowInsets.safeDrawing,
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .background(MaterialTheme.colorScheme.background),
    ) {
      AndroidView(
        factory = {
          (mainWebView.parent as? ViewGroup)?.removeView(mainWebView)
          mainWebView
        },
        modifier = Modifier
          .fillMaxSize()
          .testTag("main_webview"),
      )

      if (uiState.progress in 1..99 && uiState.error == null && !uiState.isInitialLoading) {
        LinearProgressIndicator(
          progress = { uiState.progress / 100f },
          modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
            .align(Alignment.TopCenter)
            .testTag("web_progress_bar"),
          color = MaterialTheme.colorScheme.primary,
          trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        )
      }

      AnimatedVisibility(
        visible = uiState.isInitialLoading && uiState.error == null,
        enter = fadeIn(),
        exit = fadeOut(),
      ) {
        InitialLoadingOverlay(progress = uiState.progress)
      }

      AnimatedVisibility(
        visible = uiState.error != null,
        enter = fadeIn(),
        exit = fadeOut(),
      ) {
        uiState.error?.let { error ->
          WebErrorOverlay(
            error = error,
            onRetry = {
              viewModel.clearErrorForRetry()
              mainWebView.reload()
            },
            onGoHome = {
              viewModel.clearErrorForRetry()
              mainWebView.loadUrl(WebAppConfig.INITIAL_URL)
            },
          )
        }
      }
    }
  }

  popupWebView?.let { activePopup ->
    PopupWebViewDialog(
      popupWebView = activePopup,
      title = popupTitle.ifBlank { stringResource(R.string.popup_title) },
      onReload = { activePopup.reload() },
      onDismiss = closePopup,
    )
  }

  uiState.jsDialog?.let { dialog ->
    JsDialogModal(
      dialog = dialog,
      onConfirm = { input -> viewModel.confirmJsDialog(input) },
      onCancel = { viewModel.cancelJsDialog() },
    )
  }
}

@Composable
private fun InitialLoadingOverlay(progress: Int) {
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(
        Brush.verticalGradient(
          colors = listOf(
            MaterialTheme.colorScheme.surface,
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            MaterialTheme.colorScheme.surface,
          ),
        ),
      )
      .padding(24.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier.widthIn(max = 360.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Box(
        modifier = Modifier
          .size(72.dp)
          .clip(CircleShape)
          .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Public,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier = Modifier.size(36.dp),
        )
      }

      Text(
        text = stringResource(R.string.loading_title),
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
      )

      Text(
        text = stringResource(R.string.loading_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )

      Spacer(modifier = Modifier.height(4.dp))

      if (progress > 5) {
        LinearProgressIndicator(
          progress = { progress / 100f },
          modifier = Modifier
            .fillMaxWidth(0.7f)
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp)),
        )
      } else {
        CircularProgressIndicator(
          modifier = Modifier.size(32.dp),
          strokeWidth = 3.dp,
        )
      }
    }
  }
}

@Composable
private fun WebErrorOverlay(
  error: WebError,
  onRetry: () -> Unit,
  onGoHome: () -> Unit,
) {
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .padding(24.dp),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      modifier = Modifier.widthIn(max = 420.dp),
      shape = RoundedCornerShape(24.dp),
      color = MaterialTheme.colorScheme.surfaceVariant,
      tonalElevation = 2.dp,
    ) {
      Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.errorContainer),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = if (error.isOffline) Icons.Rounded.WifiOff else Icons.Rounded.CloudOff,
            contentDescription = stringResource(R.string.cd_error_icon),
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.size(32.dp),
          )
        }

        Text(
          text = stringResource(
            if (error.isOffline) R.string.error_offline_title else R.string.error_load_title
          ),
          style = MaterialTheme.typography.headlineSmall,
          color = MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
        )

        Text(
          text = if (error.isOffline) {
            stringResource(R.string.error_offline_message)
          } else {
            stringResource(R.string.error_load_message, error.description)
          },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          OutlinedButton(
            onClick = onGoHome,
            modifier = Modifier
              .weight(1f)
              .height(48.dp)
              .testTag("home_button"),
          ) {
            Icon(
              imageVector = Icons.Rounded.Home,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.size(6.dp))
            Text(
              text = stringResource(R.string.action_open_home),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }

          Button(
            onClick = onRetry,
            modifier = Modifier
              .weight(1f)
              .height(48.dp)
              .testTag("retry_button"),
          ) {
            Icon(
              imageVector = Icons.Rounded.Refresh,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.size(6.dp))
            Text(
              text = stringResource(R.string.action_retry),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PopupWebViewDialog(
  popupWebView: WebView,
  title: String,
  onReload: () -> Unit,
  onDismiss: () -> Unit,
) {
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(
      usePlatformDefaultWidth = false,
      decorFitsSystemWindows = false,
    ),
  ) {
    Surface(
      modifier = Modifier
        .fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing),
      color = MaterialTheme.colorScheme.background,
    ) {
      Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
          title = {
            Text(
              text = title,
              style = MaterialTheme.typography.titleMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          },
          navigationIcon = {
            IconButton(
              onClick = onDismiss,
              modifier = Modifier.testTag("close_popup_button"),
            ) {
              Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.cd_close_popup),
              )
            }
          },
          actions = {
            IconButton(
              onClick = onReload,
              modifier = Modifier.testTag("reload_popup_button"),
            ) {
              Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = stringResource(R.string.cd_reload_page),
              )
            }
          },
          colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
          ),
        )

        AndroidView(
          factory = {
            (popupWebView.parent as? ViewGroup)?.removeView(popupWebView)
            popupWebView
          },
          modifier = Modifier
            .fillMaxSize()
            .testTag("popup_webview"),
        )
      }
    }
  }
}

@Composable
private fun JsDialogModal(
  dialog: JsDialogState,
  onConfirm: (String?) -> Unit,
  onCancel: () -> Unit,
) {
  var promptValue by remember(dialog) {
    mutableStateOf(if (dialog is JsDialogState.Prompt) dialog.defaultValue else "")
  }

  AlertDialog(
    onDismissRequest = onCancel,
    title = {
      Text(
        text = stringResource(R.string.app_name),
        style = MaterialTheme.typography.titleMedium,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
          text = dialog.message,
          style = MaterialTheme.typography.bodyMedium,
        )
        if (dialog is JsDialogState.Prompt) {
          OutlinedTextField(
            value = promptValue,
            onValueChange = { promptValue = it },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("js_prompt_input"),
          )
        }
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          onConfirm(if (dialog is JsDialogState.Prompt) promptValue else null)
        },
        modifier = Modifier.testTag("js_dialog_confirm_button"),
      ) {
        Text(text = stringResource(R.string.action_ok))
      }
    },
    dismissButton = if (dialog !is JsDialogState.Alert) {
      {
        TextButton(
          onClick = onCancel,
          modifier = Modifier.testTag("js_dialog_cancel_button"),
        ) {
          Text(text = stringResource(R.string.action_cancel))
        }
      }
    } else {
      null
    },
  )
}
