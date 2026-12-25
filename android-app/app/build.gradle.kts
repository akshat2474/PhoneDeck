import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.phonedeck.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.phonedeck.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 3
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        val releaseProps = Properties()
        val homePropsFile = file("${System.getProperty("user.home")}/.config/phonedeck/android-release.properties")
        val localPropsFile = rootProject.file("keystore.properties")
        when {
            homePropsFile.exists() -> homePropsFile.inputStream().use { releaseProps.load(it) }
            localPropsFile.exists() -> localPropsFile.inputStream().use { releaseProps.load(it) }
        }

        val keystorePath = System.getenv("PHONEDECK_KEYSTORE_PATH")
            ?.takeIf { it.isNotBlank() }
            ?: releaseProps.getProperty("storeFile")
        val ksStorePass = System.getenv("PHONEDECK_KEYSTORE_PASSWORD")
            ?.takeIf { it.isNotBlank() }
            ?: releaseProps.getProperty("storePassword")
        val ksAlias = System.getenv("PHONEDECK_KEY_ALIAS")
            ?.takeIf { it.isNotBlank() }
            ?: releaseProps.getProperty("keyAlias")
        val ksKeyPass = System.getenv("PHONEDECK_KEY_PASSWORD")
            ?.takeIf { it.isNotBlank() }
            ?: releaseProps.getProperty("keyPassword")

        if (!keystorePath.isNullOrBlank() && file(keystorePath).exists() && !ksStorePass.isNullOrBlank() && !ksAlias.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = ksStorePass
                keyAlias = ksAlias
                keyPassword = ksKeyPass ?: ksStorePass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val releaseSigning = signingConfigs.findByName("release")
            val allowDebugFallback = (findProperty("allowDebugReleaseSigning") as? String)?.toBoolean() == true
            val isReleaseTask = gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }
            if (releaseSigning != null) {
                signingConfig = releaseSigning
            } else if (allowDebugFallback) {
                signingConfig = signingConfigs.getByName("debug")
            } else if (isReleaseTask) {
                throw GradleException(
                    "Release signing keystore not configured. Set PHONEDECK_KEYSTORE_PATH/PASSWORD/ALIAS/PASSWORD " +
                        "or create ~/.config/phonedeck/android-release.properties (refusing to fall back to Android Debug key)."
                )
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        aidl = false
        buildConfig = false
        shaders = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
}
