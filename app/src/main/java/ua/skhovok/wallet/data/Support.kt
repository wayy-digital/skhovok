package ua.skhovok.wallet.data

import ua.skhovok.wallet.core.Family

/** The developer's own separate wallet, for those who want to say thanks. */
object Support {
    val addresses = mapOf(
        Family.BTC to "bc1qrz8val6mgxuq66ls73m0fw75ah7c0s9ekw4m4a", Family.EVM to "0x191CDE9c53Bb227b69B99Efc9BaeB9a27e6147c9",
        Family.SOL to "GSq8eTBTnid9xX78mNruTVMCdmwYEh9RU8aBbi3fguLu", Family.TRON to "TXwXvagbeyRZDTBqKqoTkaresAoHjmYeHV",
    )
    fun name(address: String): String? = if (addresses.values.any { it.equals(address, it.startsWith("0x")) }) ua.skhovok.wallet.ui.tr("Розробник Сховку", "Skhovok's developer") else null
    /** What can be given: coins worth at least [usd] dollars, the richest first. */
    fun coins(s: AppState, w: Wallet, usd: Double): List<Holding> = if (!w.canSign) emptyList() else s.holdings(w).filter { !it.asset.net.test && it.asset.net.family in addresses && it.raw.signum() > 0 && (it.value ?: 0.0) >= usd * s.rate }.sortedByDescending { it.value }
}
