package com.prince.clearit.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prince.clearit.app.navigation.ReaderRoute
import com.prince.clearit.data.billing.BillingRepository
import com.prince.clearit.data.settings.AppSettings
import com.prince.clearit.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class MainViewModel @Inject constructor(repo: SettingsRepository, private val billing: BillingRepository) : ViewModel() {
    /** null until the cached entitlement has loaded. */
    val isPremium: StateFlow<Boolean?> = billing.isPremium

    /** Re-checks Google Play (refunds, purchases made on another device). */
    fun refreshBilling() = billing.refresh()

    /** null until DataStore has emitted. */
    val settings: StateFlow<AppSettings?> =
        repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val openChannel = Channel<ReaderRoute>(Channel.BUFFERED)

    /** Files other apps asked us to open (ACTION_VIEW / ACTION_SEND). Buffered so early intents are not lost. */
    val openRequests: Flow<ReaderRoute> = openChannel.receiveAsFlow()

    fun openExternal(route: ReaderRoute) { openChannel.trySend(route) }
}
