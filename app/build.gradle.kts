plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "ua.skhovok.wallet"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "ua.skhovok.wallet"
        minSdk = 26
        targetSdk = 36
        versionCode = 54
        versionName = "1.37.0"
        // Where the newest APK lies.
        buildConfigField("String", "SITE", "\"https://skhovok-app.vercel.app\"")
        // The number of the issuer of cards in Google Wallet and the account that issues them. Without the number there is no button. Neither is a secret.
        buildConfigField("String", "GOOGLE_ISSUER", "\"${property("googleWalletIssuer")}\""); buildConfigField("String", "GOOGLE_MAIL", "\"${property("googleWalletAccount")}\"")
        // The Firebase project that carries the "look at the site" pushes. All of it lies open in every APK; the key that may send them is only on the server.
        buildConfigField("String", "PUSH_APP", "\"${property("firebaseApp")}\""); buildConfigField("String", "PUSH_PROJECT", "\"${property("firebaseProject")}\""); buildConfigField("String", "PUSH_KEY", "\"${property("firebaseClient")}\"")
        // Public identifier from dashboard.walletconnect.com, not a secret.
        buildConfigField("String", "WC_PROJECT_ID", "\"${property("walletConnectProjectId")}\"")
    }
    signingConfigs {
        create("release") {
            val f = rootProject.file("keystore/skhovok.jks")
            if (f.exists()) {
                storeFile = f
                storePassword = rootProject.file("keystore/password.properties").readText().substringAfter("=").trim()
                keyAlias = "skhovok"
                keyPassword = storePassword
            }
        }
    }
    // "site" is the APK from the app's own page and updates itself. "play" goes to Google Play and "fdroid" to the F-Droid catalogue; both bring new versions themselves.
    // PLAY: Google Play's own rules about money. SELF: the build installs its updates. ASKS: nothing is counted or reported until the person switches it on.
    flavorDimensions += "store"
    productFlavors {
        create("site") { dimension = "store"; isDefault = true; buildConfigField("boolean", "PLAY", "false"); buildConfigField("boolean", "SELF", "true"); buildConfigField("boolean", "ASKS", "false") }
        create("play") { dimension = "store"; buildConfigField("boolean", "PLAY", "true"); buildConfigField("boolean", "SELF", "false"); buildConfigField("boolean", "ASKS", "false") }
        create("fdroid") { dimension = "store"; buildConfigField("boolean", "PLAY", "false"); buildConfigField("boolean", "SELF", "false"); buildConfigField("boolean", "ASKS", "true") }
    }
    listOf("site", "play").forEach { sourceSets.getByName(it).kotlin.directories.add("src/google/java"); sourceSets.getByName(it).res.directories.add("src/google/res") }; sourceSets.getByName("fdroid").kotlin.directories.add("src/bare/java")
    listOf("play", "fdroid").forEach { sourceSets.getByName(it).kotlin.directories.add("src/still/java") }
    // Without these the same code always gives the same file, and anyone can check the published APK against it.
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without the key, as on other people's machines, the APK comes out unsigned.
            signingConfig = signingConfigs.findByName("release")?.takeIf { it.storeFile != null }
            vcsInfo.include = false
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/**", "META-INF/*.kotlin_module", "org/bouncycastle/pqc/**", "org/bouncycastle/x509/**") }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it ->
        it.maxHeapSize = "3g"; it.testLogging { showStandardStreams = true }; it.systemProperty("robolectric.pixelCopyRenderMode", "hardware"); System.getenv("ROBO_REPO")?.let { u -> it.systemProperty("robolectric.dependency.repo.url", u); it.systemProperty("robolectric.dependency.repo.id", "mirror") } } } }
    lint { checkReleaseBuilds = false }
}

composeCompiler { stabilityConfigurationFiles.add(layout.projectDirectory.file("stable.conf")) }

kotlin {
    compilerOptions {
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "androidx.compose.ui.text.ExperimentalTextApi",
            "kotlinx.coroutines.ExperimentalCoroutinesApi",
        )
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.graphics:graphics-shapes:1.1.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.navigation3:navigation3-runtime:1.2.2")
    implementation("androidx.navigation3:navigation3-ui:1.2.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-navigation3:2.11.1")
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.9.2")
    implementation("androidx.work:work-runtime:2.12.0")
    implementation("androidx.glance:glance-appwidget:1.2.0")
    implementation("androidx.glance:glance-material3:1.2.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    "siteImplementation"("com.google.android.gms:play-services-pay:16.5.0"); "playImplementation"("com.google.android.gms:play-services-pay:16.5.0")
    "siteImplementation"("com.google.firebase:firebase-messaging:26.0.3"); "playImplementation"("com.google.firebase:firebase-messaging:26.0.3")
    implementation("com.materialkolor:material-kolor:5.0.1")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("io.coil-kt.coil3:coil-compose:3.5.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.5.0")
    implementation("io.coil-kt.coil3:coil-svg:3.5.0")
    implementation("fr.acinq.bitcoin:bitcoin-kmp:0.34.2")
    implementation("fr.acinq.secp256k1:secp256k1-kmp-jni-android:0.26.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    // Comes with the camera library in a version with a known flaw (GHSA-xxph-c9ww-hj94).
    constraints { implementation("com.google.guava:guava:33.7.2-android") }

    testImplementation("junit:junit:4.13.2")
    testImplementation("fr.acinq.secp256k1:secp256k1-kmp-jni-jvm:0.26.0")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.3.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
