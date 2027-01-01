package ua.skhovok.wallet.data

import android.content.Context

/** The F-Droid version has nothing of Google in it: news comes with the usual check every 15 minutes. */
object Push {
    fun ready(ctx: Context) = Unit
    suspend fun sync(ctx: Context, doors: Set<String>) = Unit
}
