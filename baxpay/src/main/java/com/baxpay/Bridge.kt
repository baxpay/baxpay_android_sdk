package com.baxpay

import android.app.Activity
import android.content.Intent

/** For the Flutter and React Native packages, which speak in maps. One payment at a time. */
internal class Bridge {
    private var answer: ((Map<String, String>) -> Unit)? = null

    fun pay(asked: Map<String, Any?>, activity: Activity?, answer: (Map<String, String>) -> Unit) {
        if (this.answer != null) return answer(said(BaxPayResult.Failed("ALREADY_OPEN", "A payment form is already open.")))
        if (activity == null) return answer(said(BaxPayResult.Failed("NO_SCREEN", "There is no screen to show the payment form on.")))
        val request = BaxPayRequest(
            url = asked["url"] as? String ?: "",
            googlePayCountry = asked["googlePayCountry"] as? String,
            color = (asked["color"] as? Number)?.toLong()?.toInt(),
            apiUrl = asked["apiUrl"] as? String,
        )
        this.answer = answer
        @Suppress("DEPRECATION") // The app's activity may not be one of androidx.
        activity.startActivityForResult(BaxPayCheckout().createIntent(activity, request), CODE)
    }

    /** True when it was the form's end. */
    fun ended(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != CODE) return false
        val answer = answer
        this.answer = null
        answer?.invoke(said(BaxPayCheckout().parseResult(resultCode, data)))
        return true
    }

    private fun said(result: BaxPayResult) = when (result) {
        BaxPayResult.Paid -> mapOf("type" to "paid")
        BaxPayResult.Processing -> mapOf("type" to "processing")
        BaxPayResult.Canceled -> mapOf("type" to "canceled")
        is BaxPayResult.Failed -> mapOf("type" to "failed", "code" to result.code, "message" to result.message)
    }

    private companion object {
        const val CODE = 0x6278 // « bx »
    }
}
