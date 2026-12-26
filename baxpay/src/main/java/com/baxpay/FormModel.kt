package com.baxpay

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

/** How the payment partner answered one try. */
internal sealed interface Outcome {
    object Done : Outcome
    object Canceled : Outcome

    /** Refused, with what the partner says of it, most precise first. */
    class Refused(vararg val codes: String?) : Outcome

    /** No clear answer: the money may have left. */
    object Unknown : Outcome
}

/** What went wrong, in the customer's words. */
internal enum class Problem(@StringRes val text: Int, private vararg val codes: String) {
    FUNDS(R.string.baxpay_insufficient_funds, "insufficient_funds"),
    CVC(R.string.baxpay_incorrect_cvc, "incorrect_cvc", "invalid_cvc"),
    EXPIRED(R.string.baxpay_expired_card, "expired_card"),
    BANK(R.string.baxpay_authentication_failed, "authentication_failed", "payment_intent_authentication_failure"),
    TEST_CARD(R.string.baxpay_test_card_required, "test_card_required"),
    DECLINED(R.string.baxpay_card_declined, "card_declined", "lost_card", "stolen_card", "fraudulent"),
    CLOSED(R.string.baxpay_link_closed, "PAYMENT_LINK_NOT_PAYABLE"),
    TOO_MANY(R.string.baxpay_too_many_tries, "HTTP_429"),
    OTHER(R.string.baxpay_payment_failed);

    companion object {
        fun of(vararg codes: String?) = codes.firstNotNullOfOrNull { code -> entries.find { code in it.codes } } ?: OTHER
    }
}

internal data class Form(
    val checkout: Checkout? = null,
    val intent: CardIntent? = null,
    val logo: Bitmap? = null,
    val busy: Boolean = true,
    val problem: Problem? = null,
    /** The bank's check of a test key's payment. */
    val bankCheck: String? = null,
    val result: BaxPayResult? = null,
) {
    val isTest get() = checkout != null && intent == null
    val canClose get() = checkout == null || !busy
}

/**
 * What the form shows, and what each button does. [saved] lives through Android stopping the app while the customer is in
 * their bank's: the payment, and where it was.
 */
internal class FormModel(private val saved: SavedStateHandle) : ViewModel() {
    val form = MutableStateFlow(Form())
    private lateinit var payment: Payment

    private var unsure: Boolean
        get() = saved["unsure"] ?: false
        set(value) = saved.set("unsure", value)

    fun start(url: String, apiUrl: String?) {
        if (::payment.isInitialized) return
        try {
            payment = Payment(Api(url, apiUrl))
        } catch (e: BaxPayException) {
            return end(BaxPayResult.Failed(e.code, e.message))
        }
        val step: String? = saved["step"]
        if (step != null) {
            val intent = CardIntent(JSONObject(saved.get<String>("intent")!!))
            val checkout = Checkout(JSONObject(saved.get<String>("checkout")!!))
            form.value = Form(checkout, intent)
            showLogo(checkout)
            // « paying »: the partner's screen is still open above this one, and will say how it ends.
            if (step == "done") confirm(intent)
            return
        }
        viewModelScope.launch {
            try {
                begin()
                form.update { it.copy(busy = false) }
            } catch (e: BaxPayException) {
                end(BaxPayResult.Failed(e.code, e.message))
            }
        }
    }

    private suspend fun begin() {
        when (val step = payment.begin()) {
            is Step.End -> end(step.result)
            is Step.Open -> {
                saved["checkout"] = step.checkout.json
                saved["intent"] = step.intent?.json
                form.update { it.copy(checkout = step.checkout, intent = step.intent) }
                showLogo(step.checkout)
            }
        }
    }

    /** The form does not wait for it. */
    private fun showLogo(checkout: Checkout) {
        val address = checkout.logoUrl
        if (address == null || form.value.logo != null) return
        viewModelScope.launch {
            val picture = logo(address)
            form.update { it.copy(logo = picture) }
        }
    }

    fun close() {
        // A try whose end is not known may have been paid.
        if (form.value.canClose) end(if (unsure) BaxPayResult.Processing else BaxPayResult.Canceled)
    }

    /** [charge] opens the payment partner's part, which ends with [answered]. */
    fun pay(charge: (CardIntent) -> Unit) = work {
        if (unsure) askAgain()
        val intent = form.value.intent
        if (unsure || intent == null) return@work stay(Problem.OTHER)
        if (form.value.result != null) return@work
        saved["step"] = "paying"
        charge(intent)
    }

    fun answered(outcome: Outcome) {
        saved["step"] = null
        when (outcome) {
            Outcome.Done -> confirm(form.value.intent!!)
            Outcome.Canceled -> stay(null)
            is Outcome.Refused -> stay(Problem.of(*outcome.codes))
            Outcome.Unknown -> viewModelScope.launch {
                unsure = true
                askAgain()
                stay(Problem.OTHER)
            }
        }
    }

    private fun confirm(intent: CardIntent) {
        saved["step"] = "done"
        viewModelScope.launch { end(payment.confirm(intent.id)) }
    }

    /** Was the last try paid? What BaxPay answers tells it: an open checkout was not. */
    private suspend fun askAgain() = try {
        begin()
        unsure = false
    } catch (e: BaxPayException) {
        // Still not known.
    }

    fun payTestCard(card: TestCard) = test { payment.api.payTestCard(card) }

    fun answerTestBank(approved: Boolean) {
        val check = form.value.bankCheck ?: return
        form.update { it.copy(bankCheck = null) }
        test { payment.api.finishTestBankCheck(check, approved) }
    }

    private fun test(call: suspend () -> Receipt) = work {
        try {
            val check = call().challengeId
            if (check == null) end(BaxPayResult.Paid) else form.update { it.copy(bankCheck = check, busy = false) }
        } catch (e: BaxPayException) {
            stay(Problem.of(e.code))
        }
    }

    private fun work(steps: suspend () -> Unit) {
        if (form.value.busy) return
        form.update { it.copy(busy = true, problem = null) }
        viewModelScope.launch { steps() }
    }

    private fun stay(problem: Problem?) = form.update { if (it.result == null) it.copy(busy = false, problem = problem) else it }

    private fun end(result: BaxPayResult) = form.update { if (it.result == null) it.copy(busy = true, result = result) else it }
}
