package com.baxpay

/** What to do next. */
internal sealed interface Step {
    /** To be paid: with the payment partner's intent, or a test key's checkout, which has none. */
    class Open(val checkout: Checkout, val intent: CardIntent?) : Step
    class End(val result: BaxPayResult) : Step
}

/** The steps of a payment with BaxPay, without any screen. */
internal class Payment(val api: Api) {
    suspend fun begin(): Step {
        val checkout = api.checkout()
        if (checkout.status == "PAID") return Step.End(BaxPayResult.Paid)
        if (checkout.status != "PAYABLE") {
            throw BaxPayException("CHECKOUT_CLOSED", "This checkout can no longer be paid. Create a new one.")
        }
        return when (checkout.cardRail) {
            "sandbox" -> Step.Open(checkout, null)
            "stripe" -> {
                val intent = api.intent()
                when {
                    intent.alreadySucceeded -> Step.End(confirm(intent.id))
                    intent.status == "processing" -> Step.End(BaxPayResult.Processing)
                    else -> Step.Open(checkout, intent)
                }
            }
            else -> throw BaxPayException("CARD_PAYMENT_UNAVAILABLE", "This business can't take card payments yet.")
        }
    }

    /** The money may have left: whatever the answer, it is never said to have failed. */
    suspend fun confirm(intentId: String): BaxPayResult = try {
        if (api.confirm(intentId).paid) BaxPayResult.Paid else BaxPayResult.Processing
    } catch (e: BaxPayException) {
        BaxPayResult.Processing
    }
}
