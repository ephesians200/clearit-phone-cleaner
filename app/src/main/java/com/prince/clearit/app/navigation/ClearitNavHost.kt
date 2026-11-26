package com.prince.clearit.app.navigation

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavHostController
import androidx.navigation.toRoute
import com.prince.clearit.feature.category.CategoryListScreen
import com.prince.clearit.feature.category.CategoryViewerScreen
import com.prince.clearit.feature.contacts.ContactsScreen
import com.prince.clearit.feature.email.EmailScreen
import com.prince.clearit.feature.trash.TrashScreen
import com.prince.clearit.feature.compression.CompressionScreen
import com.prince.clearit.feature.dashboard.DashboardScreen
import com.prince.clearit.feature.duplicates.DuplicatesScreen
import com.prince.clearit.feature.largefiles.LargeFilesScreen
import com.prince.clearit.feature.swipe.SwipeScreen
import com.prince.clearit.feature.onboarding.OnboardingScreen
import com.prince.clearit.feature.reader.ReaderScreen
import com.prince.clearit.feature.reader.home.ReaderHomeScreen
import kotlinx.coroutines.flow.Flow
import androidx.compose.runtime.LaunchedEffect
import com.prince.clearit.feature.apps.AppsScreen
import com.prince.clearit.feature.paywall.PaywallScreen
import com.prince.clearit.feature.paywall.PremiumFeature
import com.prince.clearit.feature.settings.PrivacyPolicyScreen
import com.prince.clearit.feature.settings.SettingsScreen

/** Fade-through transitions (200–300 ms). Start destination is fixed at first composition. */
@Composable
fun ClearitNavHost(
    onboardingDone: Boolean,
    isPremium: Boolean?,
    openRequests: Flow<ReaderRoute>,
    navController: NavHostController = rememberNavController(),
) {
    // Files other apps asked us to open (Open with / Share to Clearit).
    LaunchedEffect(openRequests) { openRequests.collect { navController.navigate(it) } }
    /** Premium tools: redirect to the paywall unless unlocked. Protects every entry point, not just the dashboard tiles. */
    @Composable
    fun Gated(feature: PremiumFeature, content: @Composable () -> Unit) {
        when {
            isPremium == true || feature !in PremiumFeature.LOCKED -> content()
            isPremium == null -> Unit // entitlement still loading from disk
            else -> LaunchedEffect(Unit) {
                navController.navigate(PaywallRoute(feature.name)) { popUpTo<DashboardRoute>() }
            }
        }
    }
    NavHost(
        navController = navController,
        startDestination = if (onboardingDone) DashboardRoute else OnboardingRoute,
        enterTransition = { fadeIn(tween(300, delayMillis = 90)) },
        exitTransition = { fadeOut(tween(90)) },
        popEnterTransition = { fadeIn(tween(300, delayMillis = 90)) },
        popExitTransition = { fadeOut(tween(90)) },
    ) {
        composable<OnboardingRoute> {
            OnboardingScreen(onFinished = {
                navController.navigate(DashboardRoute) { popUpTo<OnboardingRoute> { inclusive = true } }
            })
        }
        composable<DashboardRoute> {
            DashboardScreen(
                onOpenSettings = { navController.navigate(SettingsRoute) },
                onOpenPaywall = { navController.navigate(PaywallRoute(it?.name)) },
                onOpenDuplicates = { navController.navigate(DuplicatesRoute) },
                onOpenApps = { navController.navigate(AppsRoute) },
                onOpenSwipe = { navController.navigate(SwipeRoute) },
                onOpenLargeFiles = { navController.navigate(LargeFilesRoute) },
                onOpenReader = { navController.navigate(ReaderHomeRoute) },
                onOpenCategory = { navController.navigate(CategoryListRoute(it.name)) },
                onOpenCompression = { navController.navigate(CompressionRoute) },
                onOpenTrash = { navController.navigate(TrashRoute) },
                onOpenContacts = { navController.navigate(ContactsRoute) },
                onOpenEmail = { navController.navigate(EmailRoute) },
            )
        }
        composable<DuplicatesRoute> { Gated(PremiumFeature.DUPLICATES) {
            DuplicatesScreen(
                onBack = { navController.popBackStack() },
                onPreview = { navController.navigate(ReaderRoute(it.uri, it.name, it.mime)) },
            )
        } }
        composable<CategoryListRoute> {
            CategoryListScreen(
                onBack = { navController.popBackStack() },
                onOpenFile = { category, file -> navController.navigate(CategoryViewerRoute(category.name, file.id)) },
                onOpenSettings = { navController.navigate(SettingsRoute) },
            )
        }
        composable<CategoryViewerRoute> { CategoryViewerScreen(onBack = { navController.popBackStack() }) }
        composable<CompressionRoute> { Gated(PremiumFeature.COMPRESS) {
            CompressionScreen(
                onBack = { navController.popBackStack() },
                onPlay = { uri, name -> navController.navigate(ReaderRoute(uri, name, "video/mp4")) },
            )
        } }
        composable<ReaderHomeRoute> {
            ReaderHomeScreen(
                onBack = { navController.popBackStack() },
                onOpen = { navController.navigate(ReaderRoute(it.uri, it.name.ifBlank { null }, it.mime)) },
            )
        }
        composable<ReaderRoute> { ReaderScreen(onBack = { navController.popBackStack() }) }
        composable<SwipeRoute> { Gated(PremiumFeature.SWIPE) { SwipeScreen(onBack = { navController.popBackStack() }) } }
        composable<LargeFilesRoute> { Gated(PremiumFeature.LARGE_FILES) {
            LargeFilesScreen(
                onBack = { navController.popBackStack() },
                onPreview = { navController.navigate(ReaderRoute(it.uri, it.name, it.mime)) },
            )
        } }
        composable<TrashRoute> {
            TrashScreen(
                onBack = { navController.popBackStack() },
                onPreview = { navController.navigate(ReaderRoute(it.uri, it.name, it.mime)) },
            )
        }
        composable<ContactsRoute> { Gated(PremiumFeature.CONTACTS) { ContactsScreen(onBack = { navController.popBackStack() }) } }
        composable<EmailRoute> { Gated(PremiumFeature.GMAIL) { EmailScreen(onBack = { navController.popBackStack() }) } }
        composable<AppsRoute> { Gated(PremiumFeature.APPS) { AppsScreen(onBack = { navController.popBackStack() }) } }
        composable<PaywallRoute> { entry ->
            val route = entry.toRoute<PaywallRoute>()
            val target = PremiumFeature.fromName(route.feature)
            PaywallScreen(
                feature = target,
                onBack = { navController.popBackStack() },
                // Unlocked: replace the paywall with the tool the user wanted (or just go back).
                onUnlocked = {
                    val dest: Any? = when (target) {
                        PremiumFeature.DUPLICATES -> DuplicatesRoute
                        PremiumFeature.SWIPE -> SwipeRoute
                        PremiumFeature.LARGE_FILES -> LargeFilesRoute
                        PremiumFeature.COMPRESS -> CompressionRoute
                        PremiumFeature.CONTACTS -> ContactsRoute
                        PremiumFeature.APPS -> AppsRoute
                        PremiumFeature.GMAIL -> EmailRoute
                        null -> null
                    }
                    navController.popBackStack()
                    if (dest != null) navController.navigate(dest)
                },
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenPrivacy = { navController.navigate(PrivacyPolicyRoute) },
            )
        }
        composable<PrivacyPolicyRoute> { PrivacyPolicyScreen(onBack = { navController.popBackStack() }) }
    }
}
