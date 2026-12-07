package com.bhuvan.dox.data

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import com.bhuvan.dox.util.appVersionName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Copies the installed APK into the cache and opens the Android share sheet for it. */
suspend fun shareApk(context: Context) {
    val intent = withContext(Dispatchers.IO) {
        runCatching {
            val source = File(context.applicationInfo.sourceDir)
            val folder = File(context.cacheDir, "apk").apply { mkdirs() }
            val copy = File(folder, "Dox-${context.appVersionName()}.apk")
            source.copyTo(copy, overwrite = true)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
            Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }.getOrNull()
    }
    if (intent == null) {
        Toast.makeText(context, "Couldn't prepare the APK", Toast.LENGTH_SHORT).show()
    } else {
        context.startActivity(Intent.createChooser(intent, "Share Dox APK"))
    }
}
