package com.example.webapp

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.R

data class WebViewCallbacks(
  val onPageStarted: (url: String?, canGoBack: Boolean) -> Unit,
  val onProgressChanged: (Int) -> Unit,
  val onPageFinished: (url: String?, title: String?, canGoBack: Boolean) -> Unit,
  val onTitleReceived: (String?) -> Unit,
  val onNavigationStateChanged: (Boolean) -> Unit,
  val onMainFrameError: (isOffline: Boolean, description: String, failingUrl: String) -> Unit,
  val onShowFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams?) -> Boolean,
  val onJsDialog: (JsDialogState) -> Unit,
  val onOpenPopup: (WebView) -> Unit,
  val onClosePopup: () -> Unit,
  val onPopupTitleChanged: (String) -> Unit,
  val onMessage: (String) -> Unit,
  val onRequestSafSave: (PendingSafSave) -> Unit,
)

@SuppressLint("SetJavaScriptEnabled")
fun createConfiguredWebView(
  context: Context,
  callbacks: WebViewCallbacks,
  isPopup: Boolean = false,
): WebView {
  val webView = WebView(context)
  webView.layoutParams =
    ViewGroup.LayoutParams(
      ViewGroup.LayoutParams.MATCH_PARENT,
      ViewGroup.LayoutParams.MATCH_PARENT,
    )
  webView.isVerticalScrollBarEnabled = true
  webView.isHorizontalScrollBarEnabled = false
  webView.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS

  webView.settings.apply {
    javaScriptEnabled = true
    domStorageEnabled = true
    databaseEnabled = true
    loadsImagesAutomatically = true
    useWideViewPort = true
    loadWithOverviewMode = true
    setSupportZoom(true)
    builtInZoomControls = true
    displayZoomControls = false
    setSupportMultipleWindows(true)
    javaScriptCanOpenWindowsAutomatically = true
    mediaPlaybackRequiresUserGesture = false
    allowContentAccess = true
    allowFileAccess = false
    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    cacheMode = WebSettings.LOAD_DEFAULT
    userAgentString = userAgentString.replace("; wv", "")
  }

  val cookieManager = CookieManager.getInstance()
  cookieManager.setAcceptCookie(true)
  cookieManager.setAcceptThirdPartyCookies(webView, true)

  val blobBridge =
    BlobDownloadBridge(
      context = context,
      onSaved = { fileName ->
        webView.post {
          callbacks.onMessage(context.getString(R.string.download_saved, fileName))
        }
      },
      onFailed = {
        webView.post {
          callbacks.onMessage(context.getString(R.string.download_failed))
        }
      },
      onRequestSafSave = { pending ->
        webView.post { callbacks.onRequestSafSave(pending) }
      },
    )
  webView.addJavascriptInterface(blobBridge, "AndroidBlobBridge")

  webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
    WebDownloadHandler.handleDownload(
      context = context,
      webView = webView,
      url = url,
      userAgent = userAgent,
      contentDisposition = contentDisposition,
      mimetype = mimetype,
      onMessage = callbacks.onMessage,
    )
  }

  webView.webViewClient =
    object : WebViewClient() {
      override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
      ): Boolean {
        val uri = request?.url ?: return false
        if (WebAppConfig.isExternalAppUri(uri)) {
          val opened = WebAppConfig.openExternalUri(context, uri.toString())
          if (!opened) {
            callbacks.onMessage(context.getString(R.string.no_app_for_link))
          } else if (isPopup) {
            callbacks.onClosePopup()
          }
          return true
        }
        return false
      }

      override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        if (!isPopup) {
          callbacks.onPageStarted(url, view?.canGoBack() == true)
        }
      }

      override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        CookieManager.getInstance().flush()
        if (isPopup) {
          callbacks.onPopupTitleChanged(view?.title.orEmpty())
        } else {
          callbacks.onPageFinished(url, view?.title, view?.canGoBack() == true)
        }
      }

      override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        super.doUpdateVisitedHistory(view, url, isReload)
        if (!isPopup) {
          callbacks.onNavigationStateChanged(view?.canGoBack() == true)
        }
      }

      override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?,
      ) {
        super.onReceivedError(view, request, error)
        if (!isPopup && request?.isForMainFrame == true) {
          val isOffline = !WebAppConfig.isNetworkAvailable(context)
          val desc = error?.description?.toString().orEmpty().ifBlank { "ERR_CONNECTION" }
          val failingUrl = request.url?.toString() ?: WebAppConfig.INITIAL_URL
          callbacks.onMainFrameError(isOffline, desc, failingUrl)
        }
      }

      override fun onRenderProcessGone(
        view: WebView?,
        detail: RenderProcessGoneDetail?,
      ): Boolean {
        if (!isPopup) {
          callbacks.onMainFrameError(
            !WebAppConfig.isNetworkAvailable(context),
            "Renderer reset",
            view?.url ?: WebAppConfig.INITIAL_URL,
          )
        } else {
          callbacks.onClosePopup()
        }
        return true
      }
    }

  webView.webChromeClient =
    object : WebChromeClient() {
      override fun onProgressChanged(view: WebView?, newProgress: Int) {
        super.onProgressChanged(view, newProgress)
        if (!isPopup) {
          callbacks.onProgressChanged(newProgress)
        }
      }

      override fun onReceivedTitle(view: WebView?, title: String?) {
        super.onReceivedTitle(view, title)
        if (isPopup) {
          callbacks.onPopupTitleChanged(title.orEmpty())
        } else {
          callbacks.onTitleReceived(title)
        }
      }

      override fun onShowFileChooser(
        webView: WebView?,
        filePathCallback: ValueCallback<Array<Uri>>?,
        fileChooserParams: FileChooserParams?,
      ): Boolean {
        if (filePathCallback == null) return false
        return callbacks.onShowFileChooser(filePathCallback, fileChooserParams)
      }

      override fun onJsAlert(
        view: WebView?,
        url: String?,
        message: String?,
        result: JsResult?,
      ): Boolean {
        if (result == null) return false
        callbacks.onJsDialog(JsDialogState.Alert(message.orEmpty(), result))
        return true
      }

      override fun onJsConfirm(
        view: WebView?,
        url: String?,
        message: String?,
        result: JsResult?,
      ): Boolean {
        if (result == null) return false
        callbacks.onJsDialog(JsDialogState.Confirm(message.orEmpty(), result))
        return true
      }

      override fun onJsPrompt(
        view: WebView?,
        url: String?,
        message: String?,
        defaultValue: String?,
        result: JsPromptResult?,
      ): Boolean {
        if (result == null) return false
        callbacks.onJsDialog(
          JsDialogState.Prompt(
            message = message.orEmpty(),
            defaultValue = defaultValue.orEmpty(),
            result = result,
          )
        )
        return true
      }

      override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?,
      ): Boolean {
        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
        val popupWebView = createConfiguredWebView(context, callbacks, isPopup = true)
        transport.webView = popupWebView
        resultMsg.sendToTarget()
        callbacks.onOpenPopup(popupWebView)
        return true
      }

      override fun onCloseWindow(window: WebView?) {
        if (isPopup) {
          callbacks.onClosePopup()
        }
      }
    }

  return webView
}
