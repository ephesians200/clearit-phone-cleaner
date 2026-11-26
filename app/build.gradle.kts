plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

kotlin { jvmToolchain(17) }

android {
    namespace = "com.prince.clearit"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.prince.clearit"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "0.1.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Gmail cleaner ships dark until Google OAuth verification (restricted scope) is complete.
        buildConfigField("boolean", "GMAIL_ENABLED", "false")
        // Never true in release. Debug builds can pass -PunlockPremium=true to skip the paywall while developing.
        buildConfigField("boolean", "PREMIUM_UNLOCKED", "false")
    }

    buildTypes {
        debug {
            // Lets you try the Gmail cleaner while the OAuth app is in Google's "Testing" mode (up to 100 test users).
            // Release builds keep GMAIL_ENABLED = false from defaultConfig until restricted-scope verification is done.
            buildConfigField("boolean", "GMAIL_ENABLED", "true")
            buildConfigField("boolean", "PREMIUM_UNLOCKED", (project.findProperty("unlockPremium") == "true").toString())
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.transformer)
    implementation(libs.androidx.media3.effect)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.exifinterface)
    // Gmail cleaner: Authorization API for the Gmail OAuth grant. Gmail itself is called with HttpURLConnection.
    // Not in the version catalog (not included in the upload); move it there if you prefer.
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    // One-time premium unlock. Play requires 8.0.0+ to publish updates; 9.x is Google's current recommendation.
    // Not in the version catalog (not included in the upload); move it there if you prefer.
    implementation("com.android.billingclient:billing:9.0.0")
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
}
