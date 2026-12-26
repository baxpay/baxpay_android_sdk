package com.baxpay

import android.content.Context
import androidx.core.content.ContextCompat
import com.stripe.android.PaymentAuthConfig
import com.stripe.android.PaymentAuthConfig.Stripe3ds2ButtonCustomization
import com.stripe.android.PaymentAuthConfig.Stripe3ds2UiCustomization
import com.stripe.android.PaymentConfiguration
import com.stripe.android.core.exception.APIConnectionException
import com.stripe.android.core.exception.StripeException
import com.stripe.android.exception.CardException

/**
 * The payment partner's settings. They are shared by the whole app: lent to the form while it is open, in case the app
 * uses the same library for something else.
 */
internal object Partner {
    private class Before(val key: String?, val account: String?, val bankScreens: PaymentAuthConfig?)
    private var before: Before? = null

    fun borrow(context: Context, key: String, account: String?, color: Int) {
        if (before == null) {
            val theirs = runCatching { PaymentConfiguration.getInstance(context) }.getOrNull()
            before = Before(theirs?.publishableKey, theirs?.stripeAccountId, runCatching { PaymentAuthConfig.get() }.getOrNull())
        }
        PaymentConfiguration.init(context, key, account)
        PaymentAuthConfig.init(bankScreens(context, color))
    }

    /**
     * A checkout made with a test key has no key of the partner's, and the card fields stop an app that never gave one:
     * they ask it which networks a card can choose from. This one is nobody's, and they do without the answer.
     */
    fun withoutKey(context: Context) {
        if (runCatching { PaymentConfiguration.getInstance(context) }.isFailure) PaymentConfiguration.init(context, "pk_test_none")
    }

    fun giveBack(context: Context) {
        val theirs = before ?: return
        before = null
        theirs.key?.let { PaymentConfiguration.init(context, it, theirs.account) }
        theirs.bankScreens?.let(PaymentAuthConfig::init)
    }

    /** The bank's own native screen, in the form's colours. */
    private fun bankScreens(context: Context, color: Int): PaymentAuthConfig {
        fun hex(value: Int) = String.format("#%06X", value and 0xFFFFFF)
        val (page, text, line) = listOf(R.color.baxpay_page, R.color.baxpay_text, R.color.baxpay_line).map { hex(ContextCompat.getColor(context, it)) }
        val button = Stripe3ds2ButtonCustomization.Builder().setBackgroundColor(hex(color)).setTextColor(hex(readableOn(color))).setCornerRadius(27).build()
        val look = Stripe3ds2UiCustomization.Builder()
            .setAccentColor(hex(color))
            .setToolbarCustomization(
                PaymentAuthConfig.Stripe3ds2ToolbarCustomization.Builder().setBackgroundColor(page).setStatusBarColor(page).setTextColor(text).build(),
            )
            .setLabelCustomization(PaymentAuthConfig.Stripe3ds2LabelCustomization.Builder().setHeadingTextColor(text).setTextColor(text).build())
            .setTextBoxCustomization(PaymentAuthConfig.Stripe3ds2TextBoxCustomization.Builder().setBorderColor(line).setTextColor(text).setCornerRadius(16).build())
            .setButtonCustomization(button, Stripe3ds2UiCustomization.ButtonType.SUBMIT)
            .setButtonCustomization(button, Stripe3ds2UiCustomization.ButtonType.CONTINUE)
            .setButtonCustomization(button, Stripe3ds2UiCustomization.ButtonType.NEXT)
        return PaymentAuthConfig.Builder()
            .set3ds2Config(PaymentAuthConfig.Stripe3ds2Config.Builder().setUiCustomization(look.build()).build())
            .build()
    }

    fun outcome(error: Throwable): Outcome {
        val said = (error as? StripeException)?.stripeError
        val codes = listOfNotNull(said?.declineCode, said?.code, (error as? CardException)?.code)
        // « Unexpected state »: an earlier try may have paid it.
        return if (error is APIConnectionException || codes.isEmpty() || "payment_intent_unexpected_state" in codes) Outcome.Unknown
        else Outcome.Refused(*codes.toTypedArray())
    }
}
