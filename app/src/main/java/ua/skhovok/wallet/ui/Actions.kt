package ua.skhovok.wallet.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast

fun copy(ctx: Context, text: String, sensitive: Boolean = false) {
    val clip = ClipData.newPlainText("Skhovok", text)
    if (sensitive && Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    // Android 13 and newer show their own confirmation.
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, tr("Скопійовано", "Copied"), Toast.LENGTH_SHORT).show()
}
fun paste(ctx: Context): String? = ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim()?.ifEmpty { null }
/** Opens a page in the app's own browser; if that is impossible, in the phone's. */
fun openWeb(ctx: Context, url: String) { if (!Browser.go(ctx, url)) outside(ctx, url) }
fun shareText(ctx: Context, text: String) { runCatching { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)) } }

/** Offers a picture, together with a text when there is one. The file lives in the cache and only the chosen app may read it. */
suspend fun shareImage(ctx: Context, image: android.graphics.Bitmap, text: String?, name: String = "card.png") {
    val uri = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val f = java.io.File(ctx.cacheDir, "card").apply { mkdirs(); listFiles()?.forEach { it.delete() } }.resolve(name)
        if (!f.outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } || f.length() == 0L) throw java.io.IOException("no picture")
        androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".share", f)
    }
    val i = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); if (text != null) i.putExtra(Intent.EXTRA_TEXT, text); i.clipData = ClipData.newRawUri("", uri)
    ctx.startActivity(Intent.createChooser(i, null))
}
