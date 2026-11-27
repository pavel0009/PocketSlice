package com.pavel.pocketslice.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.pavel.pocketslice.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * One-time "PocketSlice Pro" unlock through Google Play Billing.
 *
 * Create a one-time product with the id [PRODUCT_ID] in Play Console → Monetize → Products → In-app products.
 * The unlock is cached locally so Pro keeps working offline; Play is re-checked on every start.
 * Debug builds can toggle Pro freely for testing.
 */
class ProManager(context: Context) : PurchasesUpdatedListener {

    data class State(
        val isPro: Boolean = false,
        val price: String? = null,          // localized, e.g. "9,99 €" once Play answers
        val available: Boolean = false,     // Play Billing reachable and the product exists
        val busy: Boolean = false,
        val message: String? = null,
    )

    companion object {
        const val PRODUCT_ID = "pocketslice_pro"
        private const val PREF = "pro_unlocked"
    }

    private val prefs = context.getSharedPreferences("pocketslice", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(State(isPro = prefs.getBoolean(PREF, false)))
    val state: StateFlow<State> = _state.asStateFlow()
    val isDebug: Boolean get() = BuildConfig.DEBUG

    private var product: ProductDetails? = null

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    fun start() {
        if (client.isReady) { refresh(); return }
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) refresh()
            }
            override fun onBillingServiceDisconnected() { /* auto-reconnect is enabled */ }
        })
    }

    /** Loads the price and re-checks owned purchases (also used by "Restore purchase"). */
    fun refresh(userAsked: Boolean = false) {
        if (!client.isReady) { if (userAsked) note("Google Play isn't available on this device"); start(); return }
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(PRODUCT_ID).setProductType(BillingClient.ProductType.INAPP).build()
        )).build()
        client.queryProductDetailsAsync(params) { result, details ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                product = details.productDetailsList.firstOrNull()
                _state.update { it.copy(price = product?.oneTimePurchaseOfferDetails?.formattedPrice, available = product != null) }
            }
        }
        client.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        ) { result, purchases ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) return@queryPurchasesAsync
            val owned = purchases.any { PRODUCT_ID in it.products && it.purchaseState == Purchase.PurchaseState.PURCHASED }
            purchases.forEach { acknowledge(it) }
            if (owned) setPro(true)
            else if (userAsked) note("No previous purchase found for this Google account")
            // A refund removes the purchase: lock Pro again (debug builds keep their manual toggle).
            if (!owned && !isDebug && prefs.getBoolean(PREF, false)) setPro(false)
        }
    }

    fun buy(activity: Activity) {
        val p = product
        if (p == null) { note("Pro isn't available to buy right now. Check your connection and try again."); refresh(); return }
        val flow = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(
            BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(p).build()
        )).build()
        _state.update { it.copy(busy = true) }
        client.launchBillingFlow(activity, flow)
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        _state.update { it.copy(busy = false) }
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> purchases?.forEach { pur ->
                when (pur.purchaseState) {
                    Purchase.PurchaseState.PURCHASED -> { acknowledge(pur); if (PRODUCT_ID in pur.products) { setPro(true); note("Thank you! PocketSlice Pro is unlocked.") } }
                    Purchase.PurchaseState.PENDING -> note("Payment pending. Pro unlocks as soon as Google confirms it.")
                    else -> {}
                }
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> { setPro(true); note("You already own Pro. Unlocked.") }
            BillingClient.BillingResponseCode.USER_CANCELED -> {}
            else -> note("Purchase failed: ${result.debugMessage.ifEmpty { "error ${result.responseCode}" }}")
        }
    }

    /** Purchases must be acknowledged within 3 days or Google refunds them automatically. */
    private fun acknowledge(p: Purchase) {
        if (p.purchaseState != Purchase.PurchaseState.PURCHASED || p.isAcknowledged) return
        client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { }
    }

    /** Debug builds only: flip Pro on/off to test both versions of the app. */
    fun debugToggle() { if (isDebug) setPro(!_state.value.isPro) }

    fun clearMessage() = _state.update { it.copy(message = null) }

    private fun setPro(on: Boolean) {
        prefs.edit().putBoolean(PREF, on).apply()
        _state.update { it.copy(isPro = on) }
    }

    private fun note(m: String) = _state.update { it.copy(message = m) }
}
