# BaxPay for Android

Take a payment in your Android app: one call opens BaxPay's native payment form above your screen, with Compose, views or Java.

<p>
  <img src="https://docs.baxpay.com/media/sdks/android-form.webp" alt="The form on an Android phone: the seller, the amount and the card fields" width="240">
  <img src="https://docs.baxpay.com/media/sdks/android-dark.webp" alt="The form on an Android phone in dark mode, with a test key" width="240">
  <img src="https://docs.baxpay.com/media/sdks/android-declined.webp" alt="The form after a declined card: it says why, and the customer can try another card" width="240">
</p>

- **Cards and Google Pay**, in a native form: not a web page in your app.
- **The bank's check is included**: there is nothing to set up.
- **Your app never sees the card**, and never holds a key.
- **It follows the phone**: light or dark, larger text, and ten languages.
- **No answer is forgotten**: Kotlin tells you when a case is missing.

[Guide](https://docs.baxpay.com/sdks/android/) · [Test cards](https://docs.baxpay.com/sandbox/#test-cards) · [Contact](https://baxpay.com/contact)

## Contents

[What you need](#what-you-need) · [Install](#install) · [1. On your server](#1-on-your-server) · [2. In your app, with Compose](#2-in-your-app-with-compose) · [Or with views](#or-with-views) · [Or in Java](#or-in-java) · [The result](#the-result) · [Options](#options) · [Google Pay](#google-pay) · [The bank's check](#the-banks-check) · [Its look](#its-look) · [Test it](#test-it) · [If something goes wrong](#if-something-goes-wrong)

## What you need

- Android 6 (API 23) or later on the phone.
- Android Gradle plugin 9 or later, and `compileSdk` 36 or later in your app.
- A [BaxPay Business](https://baxpay.com) account with a plan.
- A server that holds your [API key](https://docs.baxpay.com/developer-portal/). The app never holds it: anyone could read it there.

Your app is made with [Flutter](https://pub.dev/packages/baxpay_flutter_sdk) or
[React Native](https://www.npmjs.com/package/@baxpay/baxpay_react_native_sdk)? Each has its own package.

## Install

Add our address to your project's settings, after the two that are there:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://maven.baxpay.com") { content { includeGroup("com.baxpay") } }
    }
}
```

Then add the library to your app:

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("com.baxpay:baxpay_android_sdk:1.0.1")
}
```

`includeGroup` keeps things tidy: your project asks our address for BaxPay only, and nothing changes for your other libraries.
In a `settings.gradle` file, the line is:

```groovy
maven { url = uri("https://maven.baxpay.com"); content { includeGroup("com.baxpay") } }
```

## 1. On your server

Your server creates a checkout for the order, and gives its `url` to the app. With
[BaxPay for Node.js](https://www.npmjs.com/package/@baxpay/baxpay_server_sdk) and Express:

```js
import express from 'express';
import { BaxPay } from '@baxpay/baxpay_server_sdk';

const app = express();
const baxpay = new BaxPay(process.env.BAXPAY_API_KEY);

app.post('/checkout', async (req, res) => {
  const order = await currentOrder(req); // yours

  // Asked again for the same order, give the same checkout:
  // two open ones could both be paid
  const kept = order.checkoutId && (await baxpay.checkouts.get(order.checkoutId));
  if (kept && kept.status === 'OPEN') return res.json({ url: kept.url });

  const checkout = await baxpay.checkouts.create({
    amountMinor: order.totalMinor, // cents: 5970 is €59.70
    orderReference: order.number,
    // Asked for, but the native form does not open them
    successUrl: 'https://shop.example/thank-you',
    cancelUrl: 'https://shop.example/cart',
  });
  await keepCheckout(order, checkout.id); // yours: save it with the order
  res.json({ url: checkout.url });
});
```

Another language? It is one call of the [API](https://docs.baxpay.com/checkouts/), `POST /v1/checkouts`. There is a
[PHP library](https://packagist.org/packages/baxpay/baxpay_php_sdk) too.

In the app, this asks your server for it:

```kotlin
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

suspend fun createCheckout(): String = withContext(Dispatchers.IO) {
    val call = URL("https://shop.example/checkout").openConnection() as HttpURLConnection
    try {
        call.requestMethod = "POST"
        if (call.responseCode != 200) throw IOException("HTTP ${call.responseCode}")
        JSONObject(call.inputStream.bufferedReader().readText()).getString("url")
    } catch (error: JSONException) {
        throw IOException(error)
    } finally {
        call.disconnect()
    }
}
```

## 2. In your app, with Compose

```kotlin
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.baxpay.BaxPayCheckout
import com.baxpay.BaxPayRequest
import com.baxpay.BaxPayResult
import java.io.IOException
import kotlinx.coroutines.launch

/**
 * onPaid shows your thank-you screen.
 * With `confirming`, it says that the payment is being confirmed.
 */
@Composable
fun PayButton(onPaid: (confirming: Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    val baxpay = rememberLauncherForActivityResult(BaxPayCheckout()) { result ->
        busy = false
        when (result) {
            BaxPayResult.Paid -> onPaid(false)
            // Say that the payment is being confirmed, never "try again"
            BaxPayResult.Processing -> onPaid(true)
            // Closed by the customer: the same checkout can be opened again
            BaxPayResult.Canceled -> Unit
            is BaxPayResult.Failed -> {
                Log.w("Pay", "${result.code} ${result.message}") // for you, in English
                problem = "This payment is not possible here."
            }
        }
    }

    fun pay() {
        busy = true
        problem = null
        scope.launch {
            try {
                baxpay.launch(BaxPayRequest(url = createCheckout()))
            } catch (error: IOException) {
                Log.w("Pay", error) // your server did not answer
                problem = "Something went wrong. Please try again."
                busy = false
            }
        }
    }

    Column {
        Button(onClick = ::pay, enabled = !busy) { Text("Pay") }
        problem?.let { Text(it) }
    }
}
```

**Ship only when your server knows.** Anyone can change what an app says. Wait for the event
[`checkout.paid`](https://docs.baxpay.com/webhooks/), or read the checkout from your server.

## Or with views

```kotlin
import android.os.Bundle
import android.util.Log
import android.widget.Button
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.baxpay.BaxPayCheckout
import com.baxpay.BaxPayRequest
import com.baxpay.BaxPayResult
import java.io.IOException
import kotlinx.coroutines.launch

class CartActivity : ComponentActivity() {
    private lateinit var payButton: Button

    // Always here, never inside a click: Android needs it to bring the result back
    private val baxpay = registerForActivityResult(BaxPayCheckout(), ::show)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.cart)
        payButton = findViewById(R.id.pay)
        payButton.setOnClickListener { pay() }
    }

    private fun pay() {
        payButton.isEnabled = false
        lifecycleScope.launch {
            try {
                baxpay.launch(BaxPayRequest(url = createCheckout()))
            } catch (error: IOException) {
                Log.w("Pay", error) // your server did not answer
                payButton.isEnabled = true
            }
        }
    }

    private fun show(result: BaxPayResult) {
        payButton.isEnabled = true
        // Yours: the same four cases as above
    }
}
```

## Or in Java

```java
import android.util.Log;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import com.baxpay.BaxPayCheckout;
import com.baxpay.BaxPayRequest;
import com.baxpay.BaxPayResult;

public class OrderActivity extends ComponentActivity {
    private final ActivityResultLauncher<BaxPayRequest> baxpay =
            registerForActivityResult(new BaxPayCheckout(), this::show);

    /** With the address that your server gave. */
    private void pay(String checkoutUrl) {
        baxpay.launch(new BaxPayRequest(checkoutUrl));
    }

    private void show(BaxPayResult result) {
        if (result instanceof BaxPayResult.Paid) {
            // Show your thank-you screen
        } else if (result instanceof BaxPayResult.Processing) {
            // The same screen: say that the payment is being confirmed
        } else if (result instanceof BaxPayResult.Failed) {
            BaxPayResult.Failed failed = (BaxPayResult.Failed) result;
            Log.w("Pay", failed.getCode() + " " + failed.getMessage());
        }
        // Canceled: nothing to do
    }
}
```

## The result

| `BaxPayResult` | What happened | What you do |
| --- | --- | --- |
| `Paid` | The payment succeeded | Show your thank-you screen |
| `Processing` | Paid, or on its way, and not confirmed yet | Show the same screen, and say that the payment is being confirmed. **Never "try again"**: the money may have left |
| `Canceled` | The customer closed the form | Nothing. The same checkout can be opened again |
| `Failed` | It cannot be paid here | Read its `code`, say it in your own words, and offer another way |

A declined card is not a result: the form says it, and the customer tries another card.

| `code` | Meaning |
| --- | --- |
| `INVALID_CHECKOUT_URL` | Give the `url` of a checkout, as BaxPay's API answered it |
| `CHECKOUT_CLOSED` | This checkout can no longer be paid: it was paid elsewhere, canceled, or it expired |
| `CARD_PAYMENT_UNAVAILABLE` | This business cannot take card payments yet |
| `ALREADY_OPEN` | A payment form is already open |
| `NETWORK` | BaxPay could not be reached |
| `PAYMENT_FAILED` | Something else went wrong: `message` says more |

The [API's own codes](https://docs.baxpay.com/errors/) come through too.

## Options

| `BaxPayRequest` | |
| --- | --- |
| `url` | **Required.** The `url` of the checkout your server created |
| `googlePayCountry` | The country of your business, in two letters (`FR`): shows [Google Pay](#google-pay) above the card fields |
| `color` | The colour of the "Pay" button. By default, the one of your payment page |

```kotlin
BaxPayRequest(
    url = createCheckout(),
    googlePayCountry = "FR",
    color = 0xFF1B7F4B.toInt(), // in Compose: Color(0xFF1B7F4B).toArgb()
)
```

## Google Pay

1. Give the country of your business, in `googlePayCountry`.
2. Add this inside `<application>`, in your `AndroidManifest.xml`:

   ```xml
   <meta-data
       android:name="com.google.android.gms.wallet.api.enabled"
       android:value="true" />
   ```

3. Before you publish the app, [ask Google for production access](https://developers.google.com/pay-wallet/products/payments/pay-api/android/guides/deploy/production-access). They approve each app that takes Google Pay.

The button appears only on the phones that can use it.

## The bank's check

When a bank wants to check the payment, its screen opens above the form, then the customer is back in it. You have nothing to
add. If Android stops your app while the customer is in their bank's, the payment is still there when they come back.

## Its look

The logo and the name at the top are yours, from your BaxPay account. The form follows the phone: light or dark, larger text,
and its language, among English, French, German, Spanish, Italian, Portuguese, Dutch, Polish, Romanian and Swedish. In any
other language, it is in English.

On a phone set to Canada, the United Kingdom or the United States, the form also asks for the card's postal code: banks check it there.

## Test it

Create the checkout with a **test key** (`bx_test_…`). The same form opens and says that no real money moves. It takes test
cards only, with any future date and any three-digit code. The emulator is enough.

| Card | Result |
| --- | --- |
| `4242 4242 4242 4242` | Paid |
| `4000 0025 0000 3155` | The bank asks for a check, then paid |
| `4000 0000 0000 9995` | Declined: the customer can try another card |

[All the test cards](https://docs.baxpay.com/sandbox/#test-cards).

## If something goes wrong

- **The app closes with "LifecycleOwners must call register before they are STARTED".** Make the launcher as a property of
  your activity or fragment, not when the button is pressed.
- **Your server is on your own computer.** From the emulator, its address is `10.0.2.2`, not `localhost`. Android also refuses
  `http` by default: [allow it for your tests only](https://developer.android.com/privacy-and-security/security-config).
- **No Google Pay button.** Check the line in the manifest and the country. The phone needs Google Pay, with a card in it.
- **The form closes at once.** Read `code` and `message`.

You have nothing to add for R8, which shrinks your app's code.

## Help

- The [guide](https://docs.baxpay.com/sdks/android/), and the guides on [checkouts](https://docs.baxpay.com/checkouts/) and [events](https://docs.baxpay.com/webhooks/).
- A question? [Write to us](https://baxpay.com/contact).

MIT licence.
