package com.baxpay

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextPaint
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.os.ConfigurationCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale
import kotlin.math.floor

/** White or black, whichever is read best on this colour. */
internal fun readableOn(color: Int) =
    if (ColorUtils.calculateContrast(Color.WHITE, ColorUtils.setAlphaComponent(color, 255)) >= 3) Color.WHITE else Color.BLACK

/** The form's words and colours. The card fields are in `CardFragment`. */
internal class FormLook(private val context: Context, private val asked: Int?) {
    val root: View = LayoutInflater.from(context).inflate(R.layout.baxpay_form, null)
    val close: View = root.findViewById(R.id.baxpay_close_button)
    val pay: View = root.findViewById(R.id.baxpay_pay_button)
    private val content: ScrollView = root.findViewById(R.id.baxpay_content)
    val rest: View = root.findViewById(R.id.baxpay_rest)
    val fieldProblem: TextView = root.findViewById(R.id.baxpay_field_problem)

    val locale: Locale = ConfigurationCompat.getLocales(context.resources.configuration)[0] ?: Locale.getDefault()

    /** The merchant's colour. */
    var color = asked ?: ContextCompat.getColor(context, R.color.baxpay_purple)
        private set

    /** What is typed can be paid. */
    var ready = false
        set(value) {
            field = value
            payable()
        }
    private var busy = false

    init {
        paint()
        val top = root.findViewById<View>(R.id.baxpay_top)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.updatePadding(left = bars.left, right = bars.right, bottom = bars.bottom)
            top.updatePadding(top = bars.top + dp(8))
            WindowInsetsCompat.CONSUMED
        }
        notice(R.id.baxpay_test_notice, R.string.baxpay_test_card_required, R.string.baxpay_test_title, R.drawable.baxpay_flask, R.color.baxpay_warm)
        fit(root.findViewById(R.id.baxpay_price))
    }

    /** The amount is never cut: a long one, or one in a phone's large text, is written smaller. */
    private fun fit(price: TextView) {
        val paint = TextPaint(price.paint) // Stays at the full size.
        (price.parent as View).addOnLayoutChangeListener { column, _, _, _, _, _, _, _, _ ->
            val needs = paint.measureText(price.text.toString())
            val size = if (needs > column.width) floor(paint.textSize * (column.width - 1) / needs) else paint.textSize
            if (size > 0 && size != price.textSize) price.post { price.setTextSize(TypedValue.COMPLEX_UNIT_PX, size) }
        }
    }

    fun show(form: Form) {
        val checkout = form.checkout
        root.findViewById<View>(R.id.baxpay_wait).isVisible = checkout == null
        for (part in listOf(R.id.baxpay_summary, R.id.baxpay_content, R.id.baxpay_bottom)) root.findViewById<View>(part).isVisible = checkout != null
        close.isEnabled = form.canClose
        close.alpha = if (form.canClose) 1f else 0.4f
        busy = form.busy
        payable()
        if (checkout == null) return
        val theirs = asked ?: checkout.color?.let { runCatching { Color.parseColor(it) }.getOrNull() }
        if (theirs != null && theirs != color) {
            color = theirs
            paint()
        }
        val price = NumberFormat.getCurrencyInstance(locale).apply { currency = Currency.getInstance(checkout.currency) }.format(checkout.amount)
        root.findViewById<TextView>(R.id.baxpay_price).text = price
        root.findViewById<TextView>(R.id.baxpay_seller).text = checkout.sellerName
        root.findViewById<ImageView>(R.id.baxpay_logo).run { isVisible = form.logo != null; setImageBitmap(form.logo) }
        root.findViewById<TextView>(R.id.baxpay_pay_text).text = context.getString(R.string.baxpay_pay, price)
        root.findViewById<View>(R.id.baxpay_test_notice).isVisible = form.isTest
        val problem = root.findViewById<View>(R.id.baxpay_problem)
        problem.isVisible = form.problem != null
        form.problem?.let {
            notice(R.id.baxpay_problem, it.text, null, R.drawable.baxpay_alert, R.color.baxpay_bad)
            // Under the fields: out of sight on a small phone.
            content.post { content.smoothScrollTo(0, problem.bottom) }
        }
    }

    fun dp(size: Int) = (size * context.resources.displayMetrics.density).toInt()

    private fun payable() {
        pay.isEnabled = ready && !busy
        pay.alpha = if (ready || busy) 1f else 0.45f
        root.findViewById<View>(R.id.baxpay_pay_wheel).isVisible = busy
        root.findViewById<View>(R.id.baxpay_pay_lock).isVisible = !busy
    }

    private fun paint() {
        val on = readableOn(color)
        val shape = GradientDrawable().apply { setColor(this@FormLook.color); cornerRadius = dp(27).toFloat() }
        pay.background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(on, 60)), shape, null)
        root.findViewById<TextView>(R.id.baxpay_pay_text).setTextColor(on)
        root.findViewById<ImageView>(R.id.baxpay_pay_lock).imageTintList = ColorStateList.valueOf(on)
        root.findViewById<ProgressBar>(R.id.baxpay_pay_wheel).indeterminateTintList = ColorStateList.valueOf(on)
        root.findViewById<ProgressBar>(R.id.baxpay_wait_wheel).indeterminateTintList = ColorStateList.valueOf(color)
        root.findViewById<View>(R.id.baxpay_top).background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0f, 0f)
            gradientRadius = dp(320).toFloat()
            colors = intArrayOf(ColorUtils.setAlphaComponent(this@FormLook.color, 51), ColorUtils.setAlphaComponent(this@FormLook.color, 0))
        }
    }

    private fun notice(id: Int, @StringRes text: Int, @StringRes title: Int?, @DrawableRes icon: Int, colorId: Int) {
        val tone = ContextCompat.getColor(context, colorId)
        root.findViewById<View>(id).apply {
            background = GradientDrawable().apply {
                setColor(ColorUtils.setAlphaComponent(tone, 26))
                setStroke(dp(1), ColorUtils.setAlphaComponent(tone, 90))
                cornerRadius = dp(16).toFloat()
            }
            findViewById<ImageView>(R.id.baxpay_notice_icon).run { setImageResource(icon); imageTintList = ColorStateList.valueOf(tone) }
            findViewById<TextView>(R.id.baxpay_notice_title).run { isVisible = title != null; title?.let(::setText) }
            findViewById<TextView>(R.id.baxpay_notice_text).run { setText(text); if (title == null) setTextColor(tone) }
        }
    }
}
