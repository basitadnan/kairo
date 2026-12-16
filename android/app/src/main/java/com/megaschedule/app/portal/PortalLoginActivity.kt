package com.megaschedule.app.portal

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import com.megaschedule.app.portal.core.PortalPolicy

/**
 * In-app WebView where the user logs in to CUOnline and solves the CAPTCHA
 * themselves. On success the WebView's cookies (including HttpOnly) are handed
 * to the encrypted vault and the service starts. Nothing is automated here.
 */
class PortalLoginActivity : Activity() {
    private lateinit var webView: WebView
    private var captured = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PortalRuntime.init(this)

        webView = WebView(this)
        setContentView(webView)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        @Suppress("DEPRECATION")
        cookies.setAcceptThirdPartyCookies(webView, true)
        // Start from a clean WebView cookie jar so the login is fresh.
        cookies.removeAllCookies(null)
        cookies.flush()

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                maybeCapture(url)
            }
        }
        webView.loadUrl(PortalPolicy.BASE_URL + "/Login/Index")
    }

    private fun maybeCapture(url: String?) {
        if (captured || url == null) return
        if (!url.startsWith(PortalPolicy.BASE_URL)) return
        val path = PortalPolicy.pathOf(url)
        if (PortalPolicy.isLoginPath(path)) return
        val cookieHeader = CookieManager.getInstance().getCookie(PortalPolicy.BASE_URL)
        if (cookieHeader.isNullOrBlank()) return
        if (CookieVault.store(this, cookieHeader)) {
            captured = true
            CookieManager.getInstance().flush()
            PortalRuntime.onLoggedIn(this)
            setResult(RESULT_OK)
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            setResult(RESULT_CANCELED)
            finish()
        }
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }
}
