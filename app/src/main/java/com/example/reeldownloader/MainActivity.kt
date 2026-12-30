package com.example.reeldownloader

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val url = intent?.getStringExtra(android.content.Intent.EXTRA_TEXT)
            ?.let { Regex("https?://\\S+").find(it)?.value }

        if (url == null) {
            Toast.makeText(this, "Link tidak ditemukan", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        DownloadService.start(this, url)
        Toast.makeText(this, "Memulai unduhan...", Toast.LENGTH_SHORT).show()
        finish()
    }
}
