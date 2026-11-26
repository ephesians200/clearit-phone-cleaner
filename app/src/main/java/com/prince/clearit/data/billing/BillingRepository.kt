package com.prince.clearit.data.billing

import android.app.Activity
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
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
import com.prince.clearit.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The Play Console product id of the one-time "Clearit Premium" in-app product (type: one-time, non-consumable). */
const val PREMIUM_PRODUCT_ID = "clearit_premium"

/** Shown only until Google Play tells us the real, localised price. */
const val FALLBACK_PRICE = "$5.99"

private val Context.billingStore by preferencesDataStore(name = "billing")

/** What the paywall needs to draw itself and react to a purchase. */
data class PaywallState(
    /** Localised price from Google Play, e.g. "$5.99". Null until Play answered. */
    val price: String? = null,
    val productReady: Boolean = false,
    val purchasing: Boolean = false,
    /** The purchase is waiting for payment (cash, bank transfer...). Premium unlocks when it completes. */
    val pending: Boolean = false,
    val error: BillingError? = null,
)

enum class BillingError { UNAVAILABLE, PRODUCT_NOT_FOUND, FAILED, NOT_FOUND_TO_RESTORE }

/**
 * One-time premium unlock through Google Play Billing.
 *
 * - [isPremium] is cached in DataStore so a paying user is never locked out offline; every successful connection to
 *   Play re-checks it, so refunds and revoked purchases are picked up too.
 * - Purchases are acknowledged here. Google refunds unacknowledged purchases after 3 days.
 * - No server: the check is done on-device against Play's own purchase list. Fine for a $5.99 unlock; add server-side
 *   verification (Play Developer API) later if piracy ever becomes a problem.
 */
@Singleton
class BillingRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val premiumKey = booleanPreferencesKey("premium")

    /** Cached entitlement. Starts as false until DataStore replies; the UI treats null as "still loading". */
    val isPremium: StateFlow<Boolean?> = context.billingStore.data
        .map { (it[premiumKey] ?: false) || BuildConfig.PREMIUM_UNLOCKED }
        .stateIn(scope, SharingStarted.Eagerly, if (BuildConfig.PREMIUM_UNLOCKED) true else null)

    private val _state = MutableStateFlow(PaywallState())
    val state: StateFlow<PaywallState> = _state.asStateFlow()

    private var productDetails: ProductDetails? = null
    private var connecting = false

    private val purchasesListener = PurchasesUpdatedListener { result, purchases ->
        _state.update { it.copy(purchasing = false) }
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> handlePurchases(purchases.orEmpty())
            BillingClient.BillingResponseCode.USER_CANCELED -> Unit
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> restore()
            else -> _state.update { it.copy(error = BillingError.FAILED) }
        }
    }

    private val client: BillingClient = BillingClient.newBuilder(context)
        .setListener(purchasesListener)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    /** Connects to Play (no-op if already connected), loads the price and re-checks what the user owns. Call on app start and resume. */
    fun refresh() {
        if (client.isReady) { loadProduct(); queryOwned(userInitiated = false); return }
        if (connecting) return
        connecting = true
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                connecting = false
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    loadProduct(); queryOwned(userInitiated = false)
                } else {
                    _state.update { it.copy(error = BillingError.UNAVAILABLE) }
                }
            }
            override fun onBillingServiceDisconnected() { connecting = false }
        })
    }

    private fun loadProduct() {
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PREMIUM_PRODUCT_ID).setProductType(BillingClient.ProductType.INAPP).build()
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()) { result, details ->
            val found = details.productDetailsList.firstOrNull()
            if (result.responseCode == BillingClient.BillingResponseCode.OK && found != null) {
                productDetails = found
                _state.update {
                    it.copy(price = found.oneTimePurchaseOfferDetails?.formattedPrice, productReady = true, error = null)
                }
            } else {
                _state.update { it.copy(productReady = false, error = BillingError.PRODUCT_NOT_FOUND) }
            }
        }
    }

    /** Starts Google Play's purchase sheet. */
    fun purchase(activity: Activity) {
        val details = productDetails
        if (details == null) { refresh(); _state.update { it.copy(error = BillingError.UNAVAILABLE) }; return }
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details).build()))
            .build()
        _state.update { it.copy(purchasing = true, error = null) }
        val result = client.launchBillingFlow(activity, params)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            _state.update { it.copy(purchasing = false, error = BillingError.FAILED) }
        }
    }

    /** "Restore purchase": asks Play what this account owns. Also runs silently on every start. */
    fun restore() {
        if (!client.isReady) { refresh(); return }
        queryOwned(userInitiated = true)
    }

    fun clearError() = _state.update { it.copy(error = null) }

    private fun queryOwned(userInitiated: Boolean) {
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { result, purchases ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                // Don't revoke on a failed query: keep whatever is cached.
                if (userInitiated) _state.update { it.copy(error = BillingError.UNAVAILABLE) }
                return@queryPurchasesAsync
            }
            val owned = purchases.any { PREMIUM_PRODUCT_ID in it.products && it.purchaseState == Purchase.PurchaseState.PURCHASED }
            handlePurchases(purchases)
            // A good answer with no premium purchase means refunded/never bought: lock again.
            if (!owned) {
                setPremium(false)
                if (userInitiated) _state.update { it.copy(error = BillingError.NOT_FOUND_TO_RESTORE) }
            }
        }
    }

    private fun handlePurchases(purchases: List<Purchase>) {
        for (p in purchases) {
            if (PREMIUM_PRODUCT_ID !in p.products) continue
            when (p.purchaseState) {
                Purchase.PurchaseState.PURCHASED -> {
                    setPremium(true)
                    _state.update { it.copy(pending = false, error = null) }
                    if (!p.isAcknowledged) {
                        client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { /* retried on next start if it failed */ }
                    }
                }
                Purchase.PurchaseState.PENDING -> _state.update { it.copy(pending = true) }
                else -> Unit
            }
        }
    }

    private fun setPremium(value: Boolean) {
        scope.launch { context.billingStore.edit { it[premiumKey] = value } }
    }
}
