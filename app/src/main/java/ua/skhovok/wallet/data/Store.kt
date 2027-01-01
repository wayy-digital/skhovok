package ua.skhovok.wallet.data

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File

/** The app's public state (no secrets), kept in memory and saved to one file a moment after each change. */
class Store(private val file: File, scope: CoroutineScope) {
    /** The previous good version, in case the main file is ever damaged. */
    private val copy = File(file.path + ".bak")
    /** A trial version knew one more kind of operation; its history must not stop the wallets from being read. */
    private fun read(f: File) = if (f.exists()) runCatching { json.decodeFromString<AppState>(f.readText().replace("\"kind\":\"FUND\"", "\"kind\":\"CONTRACT\"")) }.getOrNull() else null
    private val _state = MutableStateFlow(read(file) ?: read(copy) ?: AppState())
    val state: StateFlow<AppState> = _state
    val now: AppState get() = _state.value

    init { scope.launch(Dispatchers.IO) { _state.drop(1).collectLatest { delay(250); save() } } }

    fun update(f: (AppState) -> AppState) = _state.update(f)
    fun settings(f: (Settings) -> Settings) = update { it.copy(settings = f(it.settings)) }
    fun walletData(id: String, f: (WalletData) -> WalletData) = update { it.copy(data = it.data + (id to f(it.data[id] ?: WalletData()))) }
    /** What this object has put into the file is known to be good. Only a file from an earlier run is read through before it becomes the spare one. */
    private var good = false; private var last: AppState? = null
    @Synchronized fun save() = runCatching { val s = now; if (s === last && file.exists()) return@runCatching
        if (good && file.exists() || read(file) != null) file.copyTo(copy, overwrite = true)
        good = false; writeAtomic(file, json.encodeToString(s)); good = true; last = s
    }
    fun wipe() { _state.value = AppState(settings = Settings(tongue = now.settings.tongue), link = now.link, asked = now.asked, voice = now.voice.copy(key = null, reward = Reward())); file.delete(); copy.delete() }
}
