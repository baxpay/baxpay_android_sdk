package com.baxpay

import android.content.Context
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContract

/** How it ended. Show it to the customer, but ship on what BaxPay tells your server (`checkout.paid`). */
sealed interface BaxPayResult {
    data object Paid : BaxPayResult

    /** Paid or on its way, and not confirmed yet. Say that the payment is being confirmed, never « try again ». */
    data object Processing : BaxPayResult

    /** Closed by the customer. The same checkout can be opened again. */
    data object Canceled : BaxPayResult

    /** It can't be paid here. [message] is for you, in English: write your own words for the customer. */
    data class Failed(val code: String, val message: String) : BaxPayResult
}

/**
 * @param url The `url` of the checkout your server created.
 * @param googlePayCountry The country of your business (`FR`): shows Google Pay above the card form.
 * @param color The colour of the « Pay » button. Default: the one of your payment page.
 * @param apiUrl Only for BaxPay's own tests.
 */
class BaxPayRequest @JvmOverloads constructor(
    val url: String,
    val googlePayCountry: String? = null,
    val color: Int? = null,
    val apiUrl: String? = null,
)

/**
 * Shows the card form above your screen:
 *
 * ```
 * private val baxpay = registerForActivityResult(BaxPayCheckout()) { result -> … }
 * baxpay.launch(BaxPayRequest(url))
 * ```
 */
class BaxPayCheckout : ActivityResultContract<BaxPayRequest, BaxPayResult>() {
    override fun createIntent(context: Context, input: BaxPayRequest): Intent =
        Intent(context, BaxPayActivity::class.java)
            .putExtra(URL, input.url)
            .putExtra(GOOGLE_PAY, input.googlePayCountry)
            .putExtra(API, input.apiUrl)
            .apply { input.color?.let { putExtra(COLOR, it) } }

    override fun parseResult(resultCode: Int, intent: Intent?): BaxPayResult = when (intent?.getStringExtra(RESULT)) {
        "paid" -> BaxPayResult.Paid
        "processing" -> BaxPayResult.Processing
        "failed" -> BaxPayResult.Failed(intent.getStringExtra(CODE).orEmpty(), intent.getStringExtra(MESSAGE).orEmpty())
        "canceled" -> BaxPayResult.Canceled
        // The form did not end by itself: Android closed it, as when a « singleTask » app is opened again from its icon.
        else -> if (trying) BaxPayResult.Processing else BaxPayResult.Canceled
    }

    internal companion object {
        /** A payment is being tried: whoever closes the form now can't know that it is not paid. */
        var trying = false

        const val URL = "com.baxpay.url"
        const val GOOGLE_PAY = "com.baxpay.googlePay"
        const val COLOR = "com.baxpay.color"
        const val API = "com.baxpay.api"
        const val RESULT = "com.baxpay.result"
        const val CODE = "com.baxpay.code"
        const val MESSAGE = "com.baxpay.message"

        fun answer(result: BaxPayResult): Intent = Intent().apply {
            when (result) {
                BaxPayResult.Paid -> putExtra(RESULT, "paid")
                BaxPayResult.Processing -> putExtra(RESULT, "processing")
                BaxPayResult.Canceled -> putExtra(RESULT, "canceled")
                is BaxPayResult.Failed -> putExtra(RESULT, "failed").putExtra(CODE, result.code).putExtra(MESSAGE, result.message)
            }
        }
    }
}
