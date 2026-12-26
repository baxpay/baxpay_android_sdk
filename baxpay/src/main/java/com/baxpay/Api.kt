package com.baxpay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal class BaxPayException(val code: String, override val message: String) : Exception(message)

internal class Checkout(from: JSONObject) {
    val json = from.toString()
    val sellerName: String = from.optString("sellerName")
    val amount = BigDecimal(from.get("amount").toString())
    val currency: String = from.getString("currency")
    val status: String = from.getString("status")
    val cardRail: String? = from.optJSONObject("methods")?.text("cardRail")
    val color: String? = from.optJSONObject("branding")?.text("primaryColor")
    val logoUrl: String? = from.optJSONObject("branding")?.text("logoUrl")
}

internal class CardIntent(from: JSONObject) {
    val json = from.toString()
    val id: String = from.getString("paymentIntentId")
    val clientSecret: String = from.optString("clientSecret")
    val publishableKey: String = from.getString("publishableKey")
    val stripeAccount: String? = from.text("stripeAccount")
    val status: String? = from.text("status")
    val alreadySucceeded = from.optBoolean("alreadySucceeded")
}

internal class Receipt(json: JSONObject) {
    val paid = json.optString("status") == "PAID"
    val challengeId: String? = json.text("challengeId")
}

private fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name)

/** The public calls of one checkout: the ones BaxPay's payment page makes. */
internal class Api(checkoutUrl: String, override: String?) {
    val base: String

    init {
        // `https://pay.baxpay.com/fr/pay/link/plk_…`, or the short `https://pay.baxpay.com/plk_…`.
        val address = runCatching { URI(checkoutUrl) }.getOrNull()
        val token = address?.path?.substringAfterLast('/')?.takeIf { TOKEN.matches(it) }
        val origin = override ?: address?.takeIf { it.scheme == "https" && it.host == "pay.baxpay.com" }?.let { "https://api.baxpay.com" }
        if (token == null || origin == null) {
            throw BaxPayException("INVALID_CHECKOUT_URL", "Give the url of a checkout, as POST /v1/checkouts answered it.")
        }
        base = "$origin/v1/pay/link/$token"
    }

    suspend fun checkout() = read(call("GET", ""), ::Checkout)
    suspend fun intent() = read(call("POST", "/stripe-intent"), ::CardIntent)
    suspend fun confirm(intentId: String) = read(call("POST", "/confirm-stripe", mapOf("paymentIntentId" to intentId)), ::Receipt)
    suspend fun payTestCard(card: TestCard) = read(
        call("POST", "/card", mapOf("number" to card.number, "expMonth" to card.month, "expYear" to card.year, "cvc" to card.cvc, "holder" to "Test")),
        ::Receipt,
    )
    suspend fun finishTestBankCheck(challengeId: String, approved: Boolean) =
        read(call("POST", "/card/3ds", mapOf("challengeId" to challengeId, "outcome" to if (approved) "complete" else "fail")), ::Receipt)

    private fun <T> read(answer: String, into: (JSONObject) -> T): T = try {
        into(JSONObject(answer).getJSONObject("data"))
    } catch (e: JSONException) {
        throw BaxPayException("PAYMENT_FAILED", "BaxPay's answer could not be read.")
    }

    private suspend fun call(method: String, path: String, body: Map<String, Any>? = null): String = withContext(Dispatchers.IO) {
        try {
            val http = URL(base + path).openConnection() as HttpURLConnection
            try {
                http.requestMethod = method
                http.connectTimeout = 15_000
                http.readTimeout = 30_000
                http.useCaches = false
                http.setRequestProperty("Accept", "application/json")
                // Its words are for the developer. In other languages the API keeps only general ones for a test card's refusal.
                http.setRequestProperty("Accept-Language", "en")
                http.setRequestProperty("User-Agent", "BaxPay-Android/$VERSION")
                if (method == "POST") {
                    http.doOutput = true
                    http.setRequestProperty("Content-Type", "application/json")
                    http.outputStream.use { it.write(JSONObject(body ?: emptyMap<String, Any>()).toString().toByteArray()) }
                }
                val status = http.responseCode
                val answer = (if (status < 400) http.inputStream else http.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
                if (status !in 200..299) {
                    val refusal = runCatching { JSONObject(answer) }.getOrNull()
                    throw BaxPayException(refusal?.text("code") ?: "HTTP_$status", refusal?.text("message") ?: "BaxPay answered $status.")
                }
                answer
            } finally {
                http.disconnect()
            }
        } catch (e: IOException) {
            throw BaxPayException("NETWORK", "BaxPay could not be reached: ${e.message}")
        }
    }

    private companion object {
        val TOKEN = Regex("plk_[a-f0-9]{48}")
    }
}

private const val LOGO_MAX_BYTES = 2 * 1024 * 1024

/** The merchant's logo, or null: the form does without it. */
internal suspend fun logo(address: String): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val http = URL(address).openConnection().apply { connectTimeout = 10_000; readTimeout = 10_000 }
        val bytes = http.getInputStream().use { from ->
            val into = ByteArrayOutputStream()
            val part = ByteArray(16 * 1024)
            while (true) {
                val read = from.read(part)
                if (read < 0) break
                into.write(part, 0, read)
                if (into.size() > LOGO_MAX_BYTES) return@runCatching null
            }
            into.toByteArray()
        }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        // It is shown 96 dp wide at most: a large picture is read smaller.
        val smaller = BitmapFactory.Options().apply { inSampleSize = maxOf(size.outWidth, size.outHeight) / 512 + 1 }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, smaller)
    }.getOrNull()
}

internal class TestCard(val number: String, val month: Int, val year: Int, val cvc: String)
