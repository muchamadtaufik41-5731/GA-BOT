package com.example.webapp

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.webkit.WebView
import com.example.R
import org.json.JSONObject

data class PendingSafSave(
  val fileName: String,
  val mimeType: String,
  val bytes: ByteArray,
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is PendingSafSave) return false
    return fileName == other.fileName && mimeType == other.mimeType && bytes.contentEquals(other.bytes)
  }

  override fun hashCode(): Int {
    var result = fileName.hashCode()
    result = 31 * result + mimeType.hashCode()
    result = 31 * result + bytes.contentHashCode()
    return result
  }
}

class BlobDownloadBridge(
  private val context: Context,
  private val onSaved: (String) -> Unit,
  private val onFailed: () -> Unit,
  private val onRequestSafSave: (PendingSafSave) -> Unit,
) {
  @JavascriptInterface
  fun saveBase64File(dataUrl: String, fallbackMime: String?, suggestedName: String?) {
    try {
      val commaIndex = dataUrl.indexOf(',')
      if (commaIndex <= 0) {
        onFailed()
        return
      }
      val header = dataUrl.substring(0, commaIndex)
      val base64Payload = dataUrl.substring(commaIndex + 1)
      val detectedMime =
        header
          .substringAfter("data:", "")
          .substringBefore(";", "")
          .ifBlank { fallbackMime.orEmpty().ifBlank { "application/octet-stream" } }
      val bytes = Base64.decode(base64Payload, Base64.DEFAULT)
      val fileName = buildFileName(suggestedName, detectedMime)

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val values =
          ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, detectedMime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
          }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
          resolver.openOutputStream(uri)?.use { out -> out.write(bytes) }
          onSaved(fileName)
        } else {
          onFailed()
        }
      } else {
        onRequestSafSave(PendingSafSave(fileName = fileName, mimeType = detectedMime, bytes = bytes))
      }
    } catch (_: Exception) {
      onFailed()
    }
  }

  private fun buildFileName(suggestedName: String?, mimeType: String): String {
    val cleanSuggested = suggestedName?.trim().orEmpty()
    if (cleanSuggested.isNotEmpty() && cleanSuggested.contains('.')) {
      return cleanSuggested
    }
    val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "bin"
    val base = cleanSuggested.ifEmpty { "unduhan_${System.currentTimeMillis()}" }
    return "$base.$ext"
  }
}

object WebDownloadHandler {
  fun handleDownload(
    context: Context,
    webView: WebView,
    url: String,
    userAgent: String,
    contentDisposition: String?,
    mimetype: String?,
    onMessage: (String) -> Unit,
  ) {
    if (url.startsWith("blob:", ignoreCase = true) || url.startsWith("data:", ignoreCase = true)) {
      val guessedName =
        JSONObject.quote(URLUtil.guessFileName(url, contentDisposition, mimetype))
      val safeMime = JSONObject.quote(mimetype.orEmpty())
      val safeUrl = JSONObject.quote(url)
      val script =
        if (url.startsWith("data:", ignoreCase = true)) {
          "AndroidBlobBridge.saveBase64File($safeUrl, $safeMime, $guessedName);"
        } else {
          """
          (function() {
            fetch($safeUrl)
              .then(function(res) { return res.blob(); })
              .then(function(blob) {
                var reader = new FileReader();
                reader.onloadend = function() {
                  AndroidBlobBridge.saveBase64File(reader.result, blob.type || $safeMime, $guessedName);
                };
                reader.readAsDataURL(blob);
              })
              .catch(function() {
                AndroidBlobBridge.saveBase64File('', $safeMime, $guessedName);
              });
          })();
          """.trimIndent()
        }
      webView.evaluateJavascript(script, null)
      return
    }

    try {
      val fileName = URLUtil.guessFileName(url, contentDisposition, mimetype)
      val request =
        DownloadManager.Request(Uri.parse(url)).apply {
          setMimeType(mimetype)
          val cookies = CookieManager.getInstance().getCookie(url)
          if (!cookies.isNullOrBlank()) {
            addRequestHeader("Cookie", cookies)
          }
          addRequestHeader("User-Agent", userAgent)
          setTitle(fileName)
          setDescription(context.getString(R.string.download_started, fileName))
          setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
          } else {
            setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, fileName)
          }
        }
      val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
      dm.enqueue(request)
      onMessage(context.getString(R.string.download_started, fileName))
    } catch (_: Exception) {
      if (!WebAppConfig.openExternalUri(context, url)) {
        onMessage(context.getString(R.string.download_failed))
      }
    }
  }
}
