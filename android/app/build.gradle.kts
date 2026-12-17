import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun prop(name: String): String =
    (System.getenv(name)?.takeIf { it.isNotBlank() } ?: project.findProperty(name)?.toString() ?: "").trim()

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.linklens.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.linklens.android"
        minSdk = 26
        targetSdk = 36
        versionCode = (prop("LINKLENS_VERSION_CODE").ifEmpty { "1" }).toInt()
        versionName = prop("LINKLENS_VERSION_NAME").ifEmpty { "1.0.0" }

        manifestPlaceholders["admobAppId"] = prop("LINKLENS_ADMOB_APP_ID")
        buildConfigField("String", "ADMOB_BANNER_ID", "\"${prop("LINKLENS_ADMOB_BANNER_ID")}\"")
        buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"${prop("LINKLENS_ADMOB_INTERSTITIAL_ID")}\"")
        buildConfigField("String", "ADMOB_REWARDED_ID", "\"${prop("LINKLENS_ADMOB_REWARDED_ID")}\"")
        buildConfigField("String", "DOWNLOAD_URL", "\"${prop("LINKLENS_DOWNLOAD_URL").ifEmpty { "https://github.com/linklens/linklens/releases/latest" }}\"")
    }

    signingConfigs {
        create("release") {
            val storeFilePath = System.getenv("LINKLENS_KEYSTORE") ?: keystoreProps.getProperty("storeFile")
            if (storeFilePath != null && file(storeFilePath).exists()) {
                storeFile = file(storeFilePath)
                storePassword = System.getenv("LINKLENS_KEYSTORE_PASSWORD") ?: keystoreProps.getProperty("storePassword")
                keyAlias = System.getenv("LINKLENS_KEY_ALIAS") ?: keystoreProps.getProperty("keyAlias")
                keyPassword = System.getenv("LINKLENS_KEY_PASSWORD") ?: keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val rel = signingConfigs.getByName("release")
            signingConfig = if (rel.storeFile != null) rel else signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.07.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-service:2.9.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // QR scanning (Google code scanner, no camera permission needed)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // Ads + consent
    implementation("com.google.android.gms:play-services-ads:24.4.0")
    implementation("com.google.android.ump:user-messaging-platform:3.2.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
