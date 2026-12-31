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
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

class DownloadService : Service() {

    private var webView: WebView? = null
    private var downloadId = -1L
    private var urlAsal: String? = null
    private var sudahSubmit = false
    private var sudahKetemu = false
    private val main = Handler(Looper.getMainLooper())

    private val jsCariLink = """
        (function() {
            var terlarang = /\.(apk|apkm|xapk|exe|zip|jar|msi|dmg)([?#]|$)/i;
            var video = /\.(mp4|webm|mov)([?#]|$)/i;
            var host = location.hostname;
            var hasil = [];
            var m;
            var daftar = document.querySelectorAll('a[href], source[src], video[src]');
            for (var i = 0; i < daftar.length; i++) {
                hasil.push(daftar[i].href || daftar[i].src || '');
            }
            var html = document.documentElement.innerHTML;
            var re = /https?:\/\/[^"'\s\\<>]+/g;
            while ((m = re.exec(html)) !== null) hasil.push(m[0]);
            hasil = hasil.filter(function(h) {
                return /^https?:/.test(h) && !terlarang.test(h) &&
                       h.indexOf(host) === -1 && !/savefrom|sfrom\.net/i.test(h);
            });
            var langsung = hasil.filter(function(h) { return video.test(h); });
            var kandidat = hasil.filter(function(h) { return /download|get_?video|\/d\/|\/v\//i.test(h); });
            var pilih = langsung[0] || kandidat[0];
            if (pilih) { AndroidBridge.report('LINK:' + pilih); return 'found'; }
            return 'wait';
        })();
    """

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
        urlAsal = url
        mulai(url)
        return START_NOT_STICKY
    }

    private fun pilihSitus(url: String): String = when {
        url.contains("tiktok.com", true) -> "https://www.tikwm.com/"
        url.contains("instagram.com", true) -> "https://snapinsta.app/"
        else -> "https://en1.savefrom.net/"
    }

    private fun mulai(url: String) {
        val wv = WebView(applicationContext)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        wv.addJavascriptInterface(Bridge(), "AndroidBridge")
        wv.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(
                view: WebView?, request: WebResourceRequest?
            ): Boolean {
                val u = request?.url?.toString() ?: return false
                if (Regex("\\.(mp4|webm|mov)([?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(u)) {
                    main.post { terimaLink(u) }
                    return true
                }
                return false
            }

            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                super.onPageFinished(view, finishedUrl)
                view?.let { laporkanHalaman(it) }
                if (!sudahSubmit) {
                    sudahSubmit = true
                    kirimForm(urlAsal ?: return)
                } else if (!sudahKetemu) {
                    mulaiPolling(0)
                }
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
                    .find(el => /unduh|download|cari|go|simpan|next/i.test(el.textContent || el.value || ''));
                if (btn) btn.click(); else input.dispatchEvent(new KeyboardEvent('keydown', {key: 'Enter', keyCode: 13, bubbles: true}));
                AndroidBridge.report('FORM_SUBMITTED');
            })();
        """
        main.postDelayed({ webView?.evaluateJavascript(js, null) }, 3000)
        mulaiPolling(0)
    }

    private fun mulaiPolling(ms: Int) {
        if (sudahKetemu) return
        if (ms > 45000) {
            perbarui("Gagal: waktu habis")
            toast("Gagal: link video tidak ditemukan. Coba link lain.")
            stopDiri()
            return
        }
        main.postDelayed({
            if (sudahKetemu) return@postDelayed
            webView?.evaluateJavascript(jsCariLink) { hasil ->
                if (!hasil.contains("found")) mulaiPolling(ms + 2000)
            }
        }, 2000)
    }

    private fun terimaLink(url: String) {
        if (sudahKetemu) return
        sudahKetemu = true
        unduh(url)
        toast("✅ Sebentar Mas Ririk, video sedang diunduh!")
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
        getSystemService(NotificationManager::class.java).cancel(1)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun laporkanHalaman(wv: WebView) {
        val js = """
            JSON.stringify({
                url: location.href,
                judul: document.title,
                panjangHtml: document.documentElement.innerHTML.length,
                jumlahInput: document.querySelectorAll('input,textarea').length,
                input: [...document.querySelectorAll('input,textarea')]
                    .map(function(e){ return e.tagName + ':' + (e.type||'') + ':' + (e.placeholder||e.name||''); })
                    .slice(0, 10)
            })
        """
        wv.evaluateJavascript(js) { hasil ->
            val laporan = "=== ${System.currentTimeMillis()} ===\n$hasil\n\n"
            Log.d("ReelDL", laporan)
            simpanDebug(laporan)
        }
    }

    private fun simpanDebug(teks: String) {
        try {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "reel-debug.txt")
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/")
            }
            val uri = contentResolver.insert(
                android.provider.MediaStore.Files.getContentUri("external"), values
            ) ?: return
            contentResolver.openOutputStream(uri)?.use { it.write(teks.toByteArray()) }
        } catch (_: Exception) {}
    }

    inner class Bridge {
        @JavascriptInterface
        fun report(pesan: String) {
            main.post {
                when {
                    pesan.startsWith("LINK:") -> terimaLink(pesan.removePrefix("LINK:"))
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
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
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
