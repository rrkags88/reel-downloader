package com.example.reeldownloader

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

class DownloadService : Service() {

    private var webView: WebView? = null
    private var downloadId = -1L
    private val main = Handler(Looper.getMainLooper())

    private val selesaiReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (DownloadManager.ACTION_DOWNLOAD_COMPLETE != intent.action) return
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
            if (id != downloadId) return

            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (c.moveToFirst()) {
                    val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val ukuran = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    val tipe = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE)) ?: ""
                    val mb = ukuran / 1048576
                    val kb = ukuran / 1024

                    when {
                        status != DownloadManager.STATUS_SUCCESSFUL -> {
                            val alasan = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                            perbarui("Gagal diunduh")
                            toast("❌ Gagal (status $status, alasan $alasan)")
                        }
                        !tipe.contains("video") -> {
                            perbarui("Bukan video ($tipe)")
                            toast("❌ Yang terunduh bukan video: $tipe")
                        }
                        ukuran < 2000000 -> {
                            perbarui("File terlalu kecil (${kb} KB)")
                            toast("❌ Video terlalu kecil (${kb} KB). Coba link lain.")
                        }
                        else -> {
                            perbarui("Selesai diunduh")
                            toast("✅ Selesai! ${mb} MB · $tipe")
                        }
                    }
                }
            }
            main.postDelayed({ stopDiri() }, 5000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Reel Downloader", NotificationManager.IMPORTANCE_LOW)
        )
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            registerReceiver(selesaiReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else
            registerReceiver(selesaiReceiver, filter)

        val tipe = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        startForeground(1, notif("Membuka downloader..."), tipe)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val url = intent?.getStringExtra(EXTRA_URL)
        if (url == null) {
            stopDiri()
            return START_NOT_STICKY
        }
        mulai(url)
        return START_NOT_STICKY
    }

    private fun pilihSitus(url: String): String = when {
        url.contains("tiktok.com", true) -> "https://sfrom.co.id/"
        url.contains("instagram.com", true) -> "https://savefrom.co.id/"
        else -> "https://savefrom.co.id/"
    }

    private fun mulai(url: String) {
        val wv = WebView(applicationContext)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        wv.addJavascriptInterface(Bridge(), "AndroidBridge")
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                super.onPageFinished(view, finishedUrl)
                kirimForm(url)
            }
        }
        webView = wv
        wv.loadUrl(pilihSitus(url))
    }

    private fun kirimForm(url: String) {
        val safeUrl = url.replace("'", "\\'")
        val js = """
            (function() {
                var input = document.querySelector('input[type="text"], input[type="url"], input[type="search"], textarea');
                if (!input) { AndroidBridge.report('INPUT_NOT_FOUND'); return; }
                var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                setter.call(input, '$safeUrl');
                input.dispatchEvent(new Event('input', {bubbles: true}));
                var btn = [...document.querySelectorAll('button, a, input[type=submit]')]
                    .find(el => /unduh|download|cari|go|simpan/i.test(el.textContent || el.value || ''));
                if (btn) btn.click(); else input.dispatchEvent(new KeyboardEvent('keydown', {key: 'Enter', keyCode: 13, bubbles: true}));
                AndroidBridge.report('FORM_SUBMITTED');
            })();
        """
        main.postDelayed({ webView?.evaluateJavascript(js, null) }, 3000)
        mulaiPolling(0)
    }

    private fun mulaiPolling(ms: Int) {
        if (ms > 45000) {
            perbarui("Gagal: waktu habis")
            toast("Gagal: waktu habis. Coba lagi atau cek link-nya.")
            stopDiri()
            return
        }
        main.postDelayed({
            val js = """
                (function() {
                    var terlarang = /\.(apk|apkm|xapk|exe|zip|jar|msi|dmg)([?#]|$)/i;
                    var semua = [...document.querySelectorAll('a[href]')].map(a => a.href)
                        .filter(h => /^https?:/.test(h))
                        .filter(h => !terlarang.test(h))
                        .filter(h => !/savefrom|sfrom\.net|facebook\.com|instagram\.com|tiktok\.com|youtube\.com/i.test(h));
                    var langsung = semua.filter(h => /\.(mp4|webm|mov)([?#]|$)/i.test(h));
                    var kandidat = semua.filter(h => /download|get_?video|\/d\/|\/v\//i.test(h));
                    var pilih = langsung[0] || kandidat[0];
                    if (pilih) { AndroidBridge.report('LINK:' + pilih); return 'found'; }
                    return 'wait';
                })();
            """
            webView?.evaluateJavascript(js) { hasil ->
                if (!hasil.contains("found")) mulaiPolling(ms + 2000)
            }
        }, 2000)
    }

    private fun notif(teks: String): Notification =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Reel Downloader Ririk")
            .setContentText(teks)
            .setOngoing(true)
            .build()

    private fun perbarui(teks: String) {
        getSystemService(NotificationManager::class.java).notify(1, notif(teks))
    }

    private fun toast(teks: String) =
        Toast.makeText(this, teks, Toast.LENGTH_LONG).show()

    private fun stopDiri() {
        webView?.destroy()
        webView = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    inner class Bridge {
        @JavascriptInterface
        fun report(pesan: String) {
            main.post {
                when {
                    pesan.startsWith("LINK:") -> {
                        unduh(pesan.removePrefix("LINK:"))
                        toast("✅ Sebentar Mas Ririk, video sedang diunduh!")
                    }
                    pesan == "FORM_SUBMITTED" -> {
                        perbarui("Sedang memproses...")
                        toast("⏳ Sebentar, Mas Ririk sedang memproses...")
                    }
                    pesan == "INPUT_NOT_FOUND" -> {
                        perbarui("Gagal: halaman berubah")
                        toast("Gagal: halaman downloader berubah")
                        stopDiri()
                    }
                }
            }
        }
    }

    private fun unduh(url: String) {
        if (Regex("\\.(apk|zip|exe|jar)([?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(url)) {
            perbarui("Link bukan video")
            toast("❌ Link yang ditemukan bukan video. Coba lagi.")
            stopDiri()
            return
        }
        val ekstensi = when {
            Regex("\\.webm", RegexOption.IGNORE_CASE).containsMatchIn(url) -> ".webm"
            Regex("\\.mov", RegexOption.IGNORE_CASE).containsMatchIn(url) -> ".mov"
            else -> ".mp4"
        }
        val prefix = if (url.contains("tiktok", true)) "tiktok-" else "reel-"
        val nama = "${prefix}${System.currentTimeMillis()}$ekstensi"
        try {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle("Reel Downloader Ririk")
                .setAllowedOverRoaming(true)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, nama)
            downloadId = (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            perbarui("Mengunduh video...")
            main.postDelayed({ if (downloadId != -1L) stopDiri() }, 180000)
        } catch (e: Exception) {
            perbarui("Gagal memulai unduhan")
            toast("❌ Gagal: " + (e.message ?: "alasan tidak diketahui"))
            stopDiri()
        }
    }

    override fun onDestroy() {
        try { unregisterReceiver(selesaiReceiver) } catch (_: Exception) {}
        webView?.destroy()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URL = "url"
        private const val CHANNEL = "reel_dl"

        fun start(ctx: Context, url: String) {
            val i = Intent(ctx, DownloadService::class.java).putExtra(EXTRA_URL, url)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
            else ctx.startService(i)
        }
    }
}
