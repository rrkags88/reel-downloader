package com.example.reeldownloader

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var webView: WebView
    private var pageUrl: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Intent.ACTION_SEND == intent.action) {
            pageUrl = intent.getStringExtra(Intent.EXTRA_TEXT)
                ?.let { Regex("https?://\\S+").find(it)?.value }
        }

        // container transparan, WebView dibuat tak terlihat
        val container = FrameLayout(this)
        container.setBackgroundColor(0) // transparan

        webView = WebView(this)
        webView.settings.javaScriptEnabled = true
        webView.visibility = View.INVISIBLE // jalan di belakang, tidak digambar
        webView.addJavascriptInterface(Bridge(), "AndroidBridge")

        container.addView(webView)
        setContentView(container)
        window.decorView.setBackgroundColor(0) // jendela bening

        if (pageUrl != null) {
            processLink(pageUrl!!)
        } else {
            Toast.makeText(this, "Share link reel dari Facebook ke aplikasi ini", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun processLink(url: String) {
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                super.onPageFinished(view, finishedUrl)
                val safeUrl = url.replace("'", "\\'")
                val js = """
                    (function() {
                        var input = document.querySelector('input[type="text"], input[type="url"], input[type="search"], textarea');
                        if (!input) { AndroidBridge.report('INPUT_NOT_FOUND'); return; }
                        var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                        setter.call(input, '$safeUrl');
                        input.dispatchEvent(new Event('input', {bubbles: true}));
                        var btn = [...document.querySelectorAll('button, a, input[type=submit]')]
                            .find(el => /unduh|download|cari|go/i.test(el.textContent || el.value || ''));
                        if (btn) btn.click(); else input.dispatchEvent(new KeyboardEvent('keydown', {key: 'Enter', keyCode: 13, bubbles: true}));
                        AndroidBridge.report('FORM_SUBMITTED');
                    })();
                """
                webView.postDelayed({ webView.evaluateJavascript(js, null) }, 3000)
                startPolling(0)
            }
        }
        webView.loadUrl("https://savefrom.co.id/")
    }

    private fun startPolling(elapsed: Int) {
        if (elapsed > 40000) {
            runOnUiThread {
                Toast.makeText(this, "Gagal: waktu habis", Toast.LENGTH_LONG).show()
                finish()
            }
            return
        }
        webView.postDelayed({
            val js = """
                (function() {
                    var links = [...document.querySelectorAll('a[href]')].map(a => a.href)
                        .filter(h => /^https?:/.test(h) && !/savefrom|sfrom\.net|facebook|instagram|tiktok/i.test(h)
                                 && /\.(mp4|webm|m3u8|php\?.*|download)/i.test(h));
                    if (links.length) { AndroidBridge.report('LINK:' + links[0]); return 'found'; }
                    return 'wait';
                })();
            """
            webView.evaluateJavascript(js) { result ->
                if (!result.contains("found")) startPolling(elapsed + 2000)
            }
        }, 2000)
    }

    inner class Bridge {
        @JavascriptInterface
        fun report(message: String) {
            runOnUiThread {
                when {
                    message.startsWith("LINK:") -> {
                        downloadFile(message.removePrefix("LINK:"))
                        Toast.makeText(this@MainActivity, "✅ Sebentar Mas Ririk, video sedang diunduh!", Toast.LENGTH_LONG).show()
                        finish()
                    }
                    message == "FORM_SUBMITTED" ->
                        Toast.makeText(this@MainActivity, "⏳ Sebentar, Mas Ririk sedang memproses...", Toast.LENGTH_SHORT).show()
                    message == "INPUT_NOT_FOUND" ->
                        Toast.makeText(this@MainActivity, "Gagal: halaman savefrom berubah", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun downloadFile(url: String) {
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle("Reel Downloader Ririk")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                "reel-" + System.currentTimeMillis() + ".mp4"
            )
        (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
    }
}
