package ua.skhovok.wallet.data

import kotlinx.serialization.json.*
import java.util.UUID

/** The visiting card in the form Google Wallet takes: nothing but a name and the link behind the QR code. */
object GooglePass {
    private const val SITE = "https://skhovok-app.vercel.app/img"
    fun json(issuer: String, mail: String, name: String, link: String, id: String = UUID.randomUUID().toString(), now: Long = System.currentTimeMillis() / 1000) = buildJsonObject {
        fun JsonObjectBuilder.words(k: String, t: String) = putJsonObject(k) { putJsonObject("defaultValue") { put("language", "ru"); put("value", t) } }
        fun JsonObjectBuilder.picture(k: String, file: String) = putJsonObject(k) { putJsonObject("sourceUri") { put("uri", "$SITE/$file") } }
        put("iss", mail); put("aud", "google"); put("typ", "savetowallet"); put("iat", now); putJsonArray("origins") {}
        putJsonObject("payload") {
            putJsonArray("genericClasses") { addJsonObject { put("id", "$issuer.card") } }
            putJsonArray("genericObjects") { addJsonObject {
                put("id", "$issuer.$id"); put("classId", "$issuer.card"); put("state", "ACTIVE"); put("hexBackgroundColor", "#14170e")
                picture("logo", "wallet-logo.png"); words("cardTitle", "Сховок"); words("header", name)
                putJsonObject("barcode") { put("type", "QR_CODE"); put("value", link) }; picture("heroImage", "wallet-hero.png")
            } }
        }
    }.toString()
}
