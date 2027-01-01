package ua.skhovok.wallet

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.appLang
import java.io.File

class App : Application(), SingletonImageLoader.Factory {
    val repo: Repo by lazy { build(this, KeystoreKeys()).also { Herald.attach(this, it); ua.skhovok.wallet.widget.Tiles.follow(this, it) } }

    override fun onCreate() { super.onCreate(); Crash.watch(this); Push.ready(this) }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); appLang = repo.store.now.settings.tongue.real() }

    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory({ Http.client })); add(SvgDecoder.Factory()) }.crossfade(true).build()

    companion object {
        fun build(ctx: Context, keys: DeviceKeys): Repo {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + Crash.guard)
            val store = Store(File(ctx.filesDir, "state.json"), scope); appLang = store.now.settings.tongue.real()
            return Repo(File(ctx.cacheDir, "lists"), store, Vault(File(ctx.filesDir, "vault.json"), keys) { Uptime(android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0), android.os.SystemClock.elapsedRealtime()) }, scope, File(ctx.filesDir, "wc.box"), keys)
        }
        fun repo(ctx: Context): Repo = (ctx.applicationContext as App).repo
    }
}
