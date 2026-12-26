package com.baxpay

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle

import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.google.android.gms.wallet.button.ButtonConstants
import com.google.android.gms.wallet.button.ButtonOptions
import com.google.android.gms.wallet.button.PayButton
import com.google.android.material.textfield.TextInputLayout
import com.stripe.android.googlepaylauncher.GooglePayEnvironment
import com.stripe.android.googlepaylauncher.GooglePayLauncher
import com.stripe.android.model.ConfirmPaymentIntentParams
import com.stripe.android.payments.paymentlauncher.PaymentLauncher
import com.stripe.android.payments.paymentlauncher.PaymentResult
import com.stripe.android.view.CardMultilineWidget
import com.stripe.android.view.StripeEditText
import java.util.Locale

/**
 * The payment partner's own text fields (they read the number, the app never does), drawn as BaxPay's payment page: one
 * rounded box each. A fragment, because the partner must be ready before the screen is, with a key known only later.
 */
internal class CardFragment : Fragment() {
    private val model: FormModel by activityViewModels()
    private val look get() = (requireActivity() as BaxPayActivity).look()
    private var launcher: PaymentLauncher? = null
    private var wallet: GooglePayLauncher? = null
    private lateinit var card: CardMultilineWidget

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val given = requireArguments()
        // None for a test key's checkout: BaxPay decides from the card's number.
        val key = given.getString("key") ?: return Partner.withoutKey(requireContext())
        val account = given.getString("account")
        // Not from [look]: when Android rebuilds the screen, its fragments come back before it has one.
        Partner.borrow(requireContext(), key, account, given.getInt("color"))
        launcher = PaymentLauncher.create(this, key, account) { result ->
            model.answered(
                when (result) {
                    is PaymentResult.Completed -> Outcome.Done
                    is PaymentResult.Canceled -> Outcome.Canceled
                    is PaymentResult.Failed -> Partner.outcome(result.throwable)
                },
            )
        }
        val country = given.getString("googlePay") ?: return
        val environment = if (key.startsWith("pk_live_")) GooglePayEnvironment.Production else GooglePayEnvironment.Test
        wallet = GooglePayLauncher(
            this,
            GooglePayLauncher.Config(environment, country, given.getString("seller").orEmpty()),
            { ready -> look.root.findViewById<View>(R.id.baxpay_wallet).isVisible = ready },
            { result ->
                model.answered(
                    when (result) {
                        GooglePayLauncher.Result.Completed -> Outcome.Done
                        GooglePayLauncher.Result.Canceled -> Outcome.Canceled
                        is GooglePayLauncher.Result.Failed -> Partner.outcome(result.error)
                    },
                )
            },
        )
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        card = CardMultilineWidget(requireContext())
        val country = look.locale.country.ifEmpty { Locale.getDefault().country }
        // Banks check the postal code in these countries only. Elsewhere it is not asked.
        val asked = country in setOf("US", "CA", "GB")
        card.setShouldShowPostalCode(asked)
        card.postalCodeRequired = asked
        card.usZipCodeRequired = country == "US"
        dress()
        return card
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        card.setCardValidCallback { valid, _ -> look.ready = valid }
        look.pay.setOnClickListener { pay() }
        look.root.findViewById<PayButton>(R.id.baxpay_google_pay).apply {
            if (wallet == null) return@apply
            val night = look.root.resources.getBoolean(R.bool.baxpay_night)
            initialize(
                ButtonOptions.newBuilder()
                    .setButtonTheme(if (night) ButtonConstants.ButtonTheme.LIGHT else ButtonConstants.ButtonTheme.DARK)
                    .setButtonType(ButtonConstants.ButtonType.PLAIN)
                    .setCornerRadius(look.dp(27))
                    .setAllowedPaymentMethods(CARDS)
                    .build(),
            )
            setOnClickListener { model.pay { intent -> open { wallet?.presentForPaymentIntent(intent.clientSecret) } } }
        }
    }

    private fun pay() {
        val typed = card.paymentMethodCreateParams ?: return
        // The keyboard comes back with a field that keeps the focus.
        look.rest.requestFocus()
        requireContext().getSystemService<InputMethodManager>()?.hideSoftInputFromWindow(card.windowToken, 0)
        if (model.form.value.isTest) {
            fun digits(field: EditText) = field.text.filter(Char::isDigit).toString()
            val date = digits(card.expiryDateEditText)
            return model.payTestCard(TestCard(digits(card.cardNumberEditText), date.take(2).toInt(), 2000 + date.takeLast(2).toInt(), digits(card.cvcEditText)))
        }
        model.pay { intent ->
            open { launcher?.confirm(ConfirmPaymentIntentParams.createWithPaymentMethodCreateParams(typed, intent.clientSecret)) }
        }
    }

    /** The screen may have been rebuilt while BaxPay was asked: nothing was charged then. */
    private fun open(partner: () -> Unit) = if (isAdded) partner() else model.answered(Outcome.Canceled)

    private fun dress() {
        fun color(id: Int) = ContextCompat.getColor(requireContext(), id)
        val row = card.secondRowLayout
        val boxes = listOf(card.cardNumberTextInputLayout) + (0 until row.childCount).mapNotNull { row.getChildAt(it) as? TextInputLayout }
        for (box in boxes) {
            val field = box.editText ?: continue
            // « Filled », see-through: the name of the field moves up inside the box.
            box.boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_FILLED
            box.boxBackgroundColor = Color.TRANSPARENT
            box.boxStrokeWidth = 0
            box.boxStrokeWidthFocused = 0
            box.setBackgroundResource(R.drawable.baxpay_box)
            box.defaultHintTextColor = ColorStateList.valueOf(color(R.color.baxpay_quiet))
            box.hintTextColor = ColorStateList.valueOf(color(R.color.baxpay_quiet))
            // The space above for a name that stays outside of the box.
            (field.parent as View).updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = 0 }
            field.setBackgroundColor(Color.TRANSPARENT) // Not null: the partner would draw its own box.
            field.setPadding(look.dp(14), look.dp(25), look.dp(14), look.dp(9))
            field.minimumHeight = look.dp(58)
            field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            field.setTextColor(color(R.color.baxpay_text))
        }
        card.cardNumberTextInputLayout.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = 0 }
        card.cvcInputLayout.updateLayoutParams<LinearLayout.LayoutParams> { marginStart = look.dp(4) }
        val postalCode = row.getChildAt(row.childCount - 1) as TextInputLayout
        if (!card.usZipCodeRequired) postalCode.placeholderText = null // « 12345 » is an American one.
        // What is wrong with a field is said under them all.
        val said = mutableMapOf<View, String?>()
        fun listen(box: View) = StripeEditText.ErrorMessageListener { message ->
            said[box] = message
            box.isActivated = message != null
            val first = said.values.firstOrNull { !it.isNullOrEmpty() }
            look.fieldProblem.isVisible = first != null
            look.fieldProblem.text = first
        }
        card.setCardNumberErrorListener(listen(card.cardNumberTextInputLayout))
        card.setExpirationDateErrorListener(listen(card.expiryTextInputLayout))
        card.setCvcErrorListener(listen(card.cvcInputLayout))
        card.setPostalCodeErrorListener(listen(postalCode))
    }

    companion object {
        private const val CARDS =
            """[{"type":"CARD","parameters":{"allowedAuthMethods":["PAN_ONLY","CRYPTOGRAM_3DS"],"allowedCardNetworks":["MASTERCARD","VISA"]}}]"""

        fun of(form: Form, color: Int, googlePayCountry: String?) = CardFragment().apply {
            arguments = bundleOf(
                "key" to form.intent?.publishableKey,
                "account" to form.intent?.stripeAccount,
                "seller" to form.checkout?.sellerName,
                "googlePay" to googlePayCountry,
                "color" to color,
            )
        }
    }
}
