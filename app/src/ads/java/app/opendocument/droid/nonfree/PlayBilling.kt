package app.opendocument.droid.nonfree

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * Lite's connection to play: what the account owns, and the purchase of the yearly pass. One per
 * activity, and [end] goes with it. Every callback runs on the main thread.
 */
class PlayBilling(
    context: Context,
    private val crashManager: CrashManager,
    private val onOwned:
        (entitlement: Entitlement, purchased: Boolean, passPending: Boolean) -> Unit,
    /**
     * Play's sheet closed without a purchase - cancelled, or failed - or play could not be asked
     * what the purchase came to.
     */
    private val onPurchaseEnded: () -> Unit,
) {

    private val mainThread = Handler(Looper.getMainLooper())

    private val client =
        BillingClient.newBuilder(context.applicationContext)
            .setListener { result, _ -> onMain { onPurchasesUpdated(result) } }
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
            )
            .build()

    private var connected = false

    /** Set by [end]. Answers that arrive after it are dropped. */
    private var ended = false

    /** What waits for the connection: each is told whether it came up. */
    private val waiting = ArrayList<(Boolean) -> Unit>()

    /** The pass as [queryPassPrice] found it, which is what [buyPass] needs to start the flow. */
    private var passDetails: ProductDetails? = null
    private var passOfferToken: String? = null

    /**
     * Reports what the account owns through `onOwned`, and acknowledges what is not acknowledged
     * yet: play refunds a purchase that is not within three days. Says nothing if play did not
     * answer, so a launch without a network takes nothing away - but a purchase it was asked after
     * ends there. [purchased] is passed on: true after the purchase sheet, false for what play
     * restores. [afterSheet] says the purchase sheet led here.
     */
    fun queryOwned(purchased: Boolean = false, afterSheet: Boolean = purchased) {
        whenConnected { ok ->
            if (!ok) {
                if (afterSheet) {
                    onPurchaseEnded()
                }

                return@whenConnected
            }

            val types = listOf(BillingClient.ProductType.INAPP, BillingClient.ProductType.SUBS)
            val owned = HashMap<String, List<Purchase>>()
            var pending = types.size
            var failed = false
            var passPending = false

            for (type in types) {
                val params = QueryPurchasesParams.newBuilder().setProductType(type).build()

                client.queryPurchasesAsync(params) { result, purchases ->
                    onMain {
                        if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                            owned[type] = purchases.filter {
                                it.purchaseState == Purchase.PurchaseState.PURCHASED
                            }
                            if (
                                purchases.any {
                                    it.purchaseState == Purchase.PurchaseState.PENDING &&
                                        Entitlement.PASS_PRODUCT in productIds(it)
                                }
                            ) {
                                passPending = true
                            }
                        } else {
                            crashManager.log(
                                "billing query failed: " + type + "/" + result.responseCode
                            )

                            failed = true
                        }

                        pending--
                        if (pending == 0 && failed && afterSheet) {
                            onPurchaseEnded()
                        }
                        if (pending == 0 && !failed) {
                            owned.values.flatten().forEach(::acknowledge)

                            onOwned(
                                Entitlement.of(
                                    owned
                                        .getValue(BillingClient.ProductType.INAPP)
                                        .flatMap(::productIds),
                                    owned
                                        .getValue(BillingClient.ProductType.SUBS)
                                        .flatMap(::productIds),
                                ),
                                purchased,
                                passPending,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun productIds(purchase: Purchase): List<String> =
        purchase.productsList.map { it.productId }

    /** Calls [callback] with the yearly price in the local currency, or null if play has none. */
    fun queryPassPrice(callback: (String?) -> Unit) {
        whenConnected { ok ->
            if (!ok) {
                callback(null)

                return@whenConnected
            }

            val product =
                QueryProductDetailsParams.Product.newBuilder()
                    .setProductId(Entitlement.PASS_PRODUCT)
                    .setProductType(BillingClient.ProductType.SUBS)
                    .build()
            val params =
                QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()

            client.queryProductDetailsAsync(params) { result, details ->
                onMain {
                    if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                        crashManager.log("pass details failed: " + result.responseCode)
                    }

                    val pass = details.productDetailsList.firstOrNull()
                    // the base plan, not a promotion on top of it: that is the one with no offer id
                    val basePlan =
                        pass?.subscriptionOfferDetails?.firstOrNull {
                            it.basePlanId == Entitlement.PASS_BASE_PLAN && it.offerId == null
                        }

                    passDetails = pass
                    passOfferToken = basePlan?.offerToken

                    callback(
                        basePlan?.pricingPhases?.pricingPhaseList?.lastOrNull()?.formattedPrice
                    )
                }
            }
        }
    }

    /**
     * Starts play's purchase sheet. Asks play for the pass first if [queryPassPrice] has not found
     * it yet. Calls [onUnavailable] if play has no pass to sell, or does not open the sheet.
     */
    fun buyPass(activity: Activity, onUnavailable: () -> Unit) {
        val details = passDetails
        val offerToken = passOfferToken
        if (details != null && offerToken != null) {
            launchFlow(activity, details, offerToken, onUnavailable)

            return
        }

        // the dialog asked before the tap, but play may have been down then: one more try
        queryPassPrice {
            val foundDetails = passDetails
            val foundOfferToken = passOfferToken
            if (foundDetails == null || foundOfferToken == null) {
                onUnavailable()
            } else {
                launchFlow(activity, foundDetails, foundOfferToken, onUnavailable)
            }
        }
    }

    private fun launchFlow(
        activity: Activity,
        details: ProductDetails,
        offerToken: String,
        onUnavailable: () -> Unit,
    ) {
        val product =
            BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(details)
                .setOfferToken(offerToken)
                .build()
        val params =
            BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(product)).build()

        val result = client.launchBillingFlow(activity, params)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            crashManager.log("pass flow failed: " + result.responseCode)

            onUnavailable()
        }
    }

    fun end() {
        ended = true
        waiting.clear()

        client.endConnection()
    }

    private fun onPurchasesUpdated(result: BillingResult) {
        when (result.responseCode) {
            // asked again rather than read from the update: one answer, whichever way it came
            BillingClient.BillingResponseCode.OK -> queryOwned(purchased = true)

            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> queryOwned(afterSheet = true)

            BillingClient.BillingResponseCode.USER_CANCELED -> onPurchaseEnded()

            else -> {
                crashManager.log("purchase failed: " + result.responseCode)

                onPurchaseEnded()
            }
        }
    }

    private fun onMain(action: () -> Unit) {
        mainThread.post {
            if (!ended) {
                action()
            }
        }
    }

    private fun acknowledge(purchase: Purchase) {
        if (purchase.isAcknowledged) {
            return
        }

        val params =
            AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()

        client.acknowledgePurchase(params) { result ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                // the next launch tries again, well inside the three days
                crashManager.log("acknowledge failed: " + result.responseCode)
            }
        }
    }

    private fun whenConnected(action: (Boolean) -> Unit) {
        if (connected) {
            action(true)

            return
        }

        waiting.add(action)

        // the first one to wait has already asked for the connection
        if (waiting.size > 1) {
            return
        }

        client.startConnection(
            object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    onMain {
                        connected = result.responseCode == BillingClient.BillingResponseCode.OK
                        if (!connected) {
                            crashManager.log("billing setup failed: " + result.responseCode)
                        }

                        val actions = waiting.toList()
                        waiting.clear()

                        actions.forEach { it(connected) }
                    }
                }

                override fun onBillingServiceDisconnected() {
                    // the next call connects again. a drop before the setup finished would
                    // otherwise leave the waiting calls, and every later one, unanswered
                    onMain {
                        connected = false

                        val actions = waiting.toList()
                        waiting.clear()

                        actions.forEach { it(false) }
                    }
                }
            }
        )
    }
}
