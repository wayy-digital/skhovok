package ua.skhovok.wallet.data

import ua.skhovok.wallet.core.Family
import java.math.BigInteger

/** What Skhovok earns: a share of swaps and of pictures that people sell here. It is written into the operation itself, goes to one address that no server can change, and is shown before anything is signed. Sending, receiving, deposits and the coin for fees are free of it. */
object Cut {
    val to: String = Support.addresses.getValue(Family.EVM)
    /** In hundredths of a percent. */ const val SWAP = 50; const val PICTURE = 300
    private val ALL = BigInteger.valueOf(10_000)
    fun of(sum: BigInteger, share: Int): BigInteger = sum * BigInteger.valueOf(share.toLong()) / ALL
    /** The same share as people write it. */ fun percent(share: Int) = share / 100.0
}
