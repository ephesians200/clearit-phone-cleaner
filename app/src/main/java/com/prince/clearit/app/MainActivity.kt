package com.prince.clearit.app

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prince.clearit.app.navigation.ClearitNavHost
import com.prince.clearit.app.navigation.ReaderRoute
import com.prince.clearit.app.theme.ClearitTheme
import com.prince.clearit.data.settings.ThemeMode
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val mainViewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Only on a fresh launch: after rotation the same intent is redelivered and must not reopen the file.
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val vm: MainViewModel = hiltViewModel()
            val settings by vm.settings.collectAsStateWithLifecycle()
            val dark = when (settings?.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                else -> isSystemInDarkTheme()
            }
            ClearitTheme(darkTheme = dark) {
                // Wait for DataStore so the start destination is correct (no onboarding flash).
                val premium by vm.isPremium.collectAsStateWithLifecycle()
                settings?.let { ClearitNavHost(onboardingDone = it.onboardingDone, isPremium = premium, openRequests = vm.openRequests) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        mainViewModel.refreshBilling()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** Intents come from other apps and are untrusted: accept only a content:// stream, never file:// or http. */
    private fun handleIntent(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND ->
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        if (uri == null || uri.scheme != ContentResolver.SCHEME_CONTENT) return
        mainViewModel.openExternal(ReaderRoute(uri = uri.toString(), name = null, mime = intent.type))
    }
}
