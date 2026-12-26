package com.baxpay

import android.os.Bundle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.commitNow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

/** The whole screen: the form is a fragment of it, made once the payment partner's key is known. */
internal class BaxPayActivity : AppCompatActivity() {
    private val model: FormModel by viewModels()
    private lateinit var look: FormLook
    private var bank: AlertDialog? = null

    /** This screen is the open one, not a second one that was refused. */
    private var mine = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && open) {
            return finishWith(BaxPayResult.Failed("ALREADY_OPEN", "A payment form is already open."))
        }
        open = true
        mine = true
        BaxPayCheckout.trying = savedInstanceState != null && BaxPayCheckout.trying
        look = FormLook(this, if (intent.hasExtra(BaxPayCheckout.COLOR)) intent.getIntExtra(BaxPayCheckout.COLOR, 0) else null)
        setContentView(look.root)
        look.close.setOnClickListener { model.close() }
        onBackPressedDispatcher.addCallback(this) { model.close() }
        model.start(intent.getStringExtra(BaxPayCheckout.URL).orEmpty(), intent.getStringExtra(BaxPayCheckout.API))
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { model.form.collect(::show) } }
    }

    private fun show(form: Form) {
        form.result?.let { return finishWith(it) }
        BaxPayCheckout.trying = !form.canClose
        look.show(form)
        if (form.checkout != null && supportFragmentManager.findFragmentById(R.id.baxpay_fields) == null) {
            supportFragmentManager.commitNow {
                add(R.id.baxpay_fields, CardFragment.of(form, look.color, intent.getStringExtra(BaxPayCheckout.GOOGLE_PAY)))
            }
        }
        if (form.bankCheck == null) {
            bank?.dismiss()
            bank = null
        } else if (bank == null) {
            bank = AlertDialog.Builder(this)
                .setTitle(R.string.baxpay_bank_title)
                .setMessage(R.string.baxpay_bank_body)
                .setPositiveButton(R.string.baxpay_bank_approve) { _, _ -> model.answerTestBank(true) }
                .setNegativeButton(R.string.baxpay_bank_refuse) { _, _ -> model.answerTestBank(false) }
                .setCancelable(false)
                .show()
        }
    }

    private fun finishWith(result: BaxPayResult) {
        setResult(RESULT_OK, BaxPayCheckout.answer(result))
        finish()
    }

    override fun onDestroy() {
        bank?.dismiss()
        if (mine && isFinishing) {
            Partner.giveBack(this)
            open = false
        }
        super.onDestroy()
    }

    /** The fragment's parts are in this screen's layout. */
    internal fun look() = look

    private companion object {
        var open = false
    }
}
