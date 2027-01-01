package com.example.ui.screens

import com.example.ui.components.OptionSheet
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.SiteAccount
import com.example.core.SiteAccounts
import com.example.core.SiteCookies
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.i18n.LocalPageStrings
import com.example.ui.theme.FerroRadius
import com.example.ui.theme.FerroSpace

/** What signing in to one site means, and the way in and out. */
@Composable
internal fun AccountSheet(site: SiteAccount, signedIn: Boolean, onDismiss: () -> Unit) {
    val page = LocalPageStrings.current
    var signingIn by rememberSaveable { mutableStateOf(false) }
    if (signingIn) {
        SignInPage(site, onClose = onDismiss)
        return
    }
    OptionSheet(if (site.experimental) page.experimental(site.label) else site.label, onDismiss) {
        Column(
            Modifier.padding(horizontal = FerroSpace.Lg),
            verticalArrangement = Arrangement.spacedBy(FerroSpace.Md)
        ) {
            Text(page.accountUse(site.label), style = MaterialTheme.typography.bodyLarge)
            Text(page.accountRisk, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(
                onClick = { signingIn = true },
                shape = FerroRadius.Full,
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("account_sign_in")
            ) { Text(if (signedIn) page.signInAgain else page.signIn) }
            if (signedIn) {
                TextButton(
                    onClick = { SiteAccounts.signOut(site); onDismiss() },
                    modifier = Modifier.fillMaxWidth().testTag("account_sign_out")
                ) { Text(page.signOut, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** The site's own sign-in page. It closes itself once the site has set the cookies of a finished sign-in. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SignInPage(site: SiteAccount, onClose: () -> Unit) {
    val page = LocalPageStrings.current
    val strings = LocalFerroStrings.current
    var loading by remember { mutableStateOf(true) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(end = FerroSpace.Lg), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = strings.backContentDesc) }
                    Text(site.label, style = MaterialTheme.typography.titleMedium)
                }
                if (site == SiteAccount.YOUTUBE) {
                    Text(
                        page.googlePasskeyHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = FerroSpace.Lg, end = FerroSpace.Lg, bottom = FerroSpace.Sm)
                    )
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { context ->
                        forgetBrowsing()
                        WebView(context).apply {
                            // Without a height of its own the page is laid out 0 high, and these sites then show nothing
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            // Google turns away a browser that says it is part of an app
                            settings.userAgentString = settings.userAgentString.replace("; wv", "").replace(Regex("Version/\\S+ "), "")
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                private var done = false

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                    request.isForMainFrame && !site.mayOpen(request.url.toString())

                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { loading = true }

                                override fun onPageFinished(view: WebView, url: String) {
                                    loading = false
                                    finishIfSignedIn(url)
                                }

                                // These sites also change pages without loading one
                                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = finishIfSignedIn(url)

                                private fun finishIfSignedIn(url: String) {
                                    if (done || SiteAccount.forLink(url) != site) return
                                    val cookies = SiteCookies.parse(CookieManager.getInstance().getCookie(site.siteUrl))
                                    if (!site.isSignedIn(cookies)) return
                                    done = true
                                    if (!SiteAccounts.save(site, cookies)) Toast.makeText(context, page.signInFailed, Toast.LENGTH_LONG).show()
                                    post(onClose)
                                }
                            }
                            loadUrl(site.loginUrl)
                        }
                    },
                    onRelease = { view ->
                        view.stopLoading()
                        view.destroy()
                        forgetBrowsing()
                    }
                )
            }
        }
    }
}

/**
 * The session lives in Ferro's own file only: a browser that keeps it too would renew it and make that file stale.
 * Only what belongs to these sites goes: the web page of the app keeps its YouTube session in the same browser.
 */
private fun forgetBrowsing() {
    val cookies = CookieManager.getInstance()
    for (site in listOf("facebook.com", "instagram.com", "threads.com", "threads.net")) {
        for (host in listOf(site, "www.$site", "m.$site")) {
            WebStorage.getInstance().deleteOrigin("https://$host")
            SiteCookies.parse(cookies.getCookie("https://$host/")).keys.forEach { name ->
                val gone = "$name=; Max-Age=0; Path=/; Secure"
                cookies.setCookie("https://$host/", gone)
                if (!name.startsWith("__Host-")) cookies.setCookie("https://$host/", "$gone; Domain=.$site")
            }
        }
    }
    cookies.flush()
}
