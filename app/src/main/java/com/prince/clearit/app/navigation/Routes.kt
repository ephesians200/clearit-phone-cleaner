package com.prince.clearit.app.navigation

import kotlinx.serialization.Serializable

@Serializable data object OnboardingRoute
@Serializable data object DashboardRoute
@Serializable data object SettingsRoute
@Serializable data object DuplicatesRoute
@Serializable data object SwipeRoute
@Serializable data object LargeFilesRoute
@Serializable data object ReaderHomeRoute
@Serializable data class ReaderRoute(val uri: String, val name: String? = null, val mime: String? = null)
@Serializable data class CategoryListRoute(val category: String)
@Serializable data class CategoryViewerRoute(val category: String, val startId: String)
@Serializable data object CompressionRoute
@Serializable data object TrashRoute
@Serializable data object ContactsRoute
@Serializable data object EmailRoute
@Serializable data object PrivacyPolicyRoute
@Serializable data object AppsRoute
@Serializable data class PaywallRoute(val feature: String? = null)
