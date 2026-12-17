package com.example.webapp

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.webkit.MimeTypeMap

object WebAppConfig {
  const val INITIAL_URL =
    "https://script.google.com/macros/s/AKfycbzoSfD-JbuYVq8zTZUb8o0AjlKEhfmOnMWbmqayPV97yI1_Ybq0A2i9iwzfM4EyQ-Yfrw/exec"

  private val EXTERNAL_APP_HOSTS =
    setOf(
      "wa.me",
      "api.whatsapp.com",
      "chat.whatsapp.com",
      "play.google.com",
      "maps.app.goo.gl",
      "t.me",
    )

  fun isExternalAppUri(uri: Uri): Boolean {
    val scheme = uri.scheme?.lowercase().orEmpty()
    if (scheme !in setOf("http", "https", "about", "blob", "data", "javascript")) {
      return true
    }
    val host = uri.host?.lowercase().orEmpty()
    return EXTERNAL_APP_HOSTS.any { externalHost ->
      host == externalHost || host.endsWith(".$externalHost")
    }
  }

  fun openExternalUri(context: Context, url: String): Boolean {
    return try {
      val intent =
        if (url.startsWith("intent://", ignoreCase = true)) {
          Intent.parseUri(url, Intent.URI_INTENT_SCHEME).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
        } else {
          Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
        }
      context.startActivity(intent)
      true
    } catch (_: Exception) {
      if (url.startsWith("intent://", ignoreCase = true)) {
        try {
          val parsed = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
          val fallback = parsed.getStringExtra("browser_fallback_url")
          if (!fallback.isNullOrBlank()) {
            context.startActivity(
              Intent(Intent.ACTION_VIEW, Uri.parse(fallback)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
              }
            )
            return true
          }
        } catch (_: Exception) {
          return false
        }
      }
      false
    }
  }

  fun isNetworkAvailable(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
      ?: return true
    val network = cm.activeNetwork ?: return false
    val capabilities = cm.getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
  }

  fun resolveMimeTypes(acceptTypes: Array<String>?): Array<String> {
    if (acceptTypes.isNullOrEmpty()) return arrayOf("*/*")
    val mimeMap = MimeTypeMap.getSingleton()
    val resolved =
      acceptTypes
        .flatMap { it.split(",") }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { entry ->
          when {
            entry == "*/*" -> "*/*"
            entry.contains("/") -> entry
            entry.startsWith(".") ->
              mimeMap.getMimeTypeFromExtension(entry.removePrefix(".").lowercase())
            else -> mimeMap.getMimeTypeFromExtension(entry.lowercase())
          }
        }
        .distinct()
    return if (resolved.isEmpty()) arrayOf("*/*") else resolved.toTypedArray()
  }
}
