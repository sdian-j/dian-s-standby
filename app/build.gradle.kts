import java.util.Properties
import java.io.FileInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    FileInputStream(keystorePropertiesFile).use { keystoreProperties.load(it) }
}

android {
    namespace = "com.galaxystandby.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.galaxystandby.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 1010001
        versionName = "1.1.0"

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        getByName("debug") {
            if (keystorePropertiesFile.exists()) {
                val storeFileName = keystoreProperties.getProperty("storeFile", "personal-standby.jks")
                val targetKeystore = file(storeFileName)
                if (targetKeystore.exists()) {
                    storeFile = targetKeystore
                    storePassword = keystoreProperties.getProperty("storePassword", "android")
                    keyAlias = keystoreProperties.getProperty("keyAlias", "standbykey")
                    keyPassword = keystoreProperties.getProperty("keyPassword", "android")
                }
            }
        }
        create("release") {
            if (keystorePropertiesFile.exists()) {
                val releaseStoreFileName = keystoreProperties.getProperty("releaseStoreFile", keystoreProperties.getProperty("storeFile", "personal-standby.jks"))
                val targetKeystore = file(releaseStoreFileName)
                if (targetKeystore.exists()) {
                    storeFile = targetKeystore
                    storePassword = keystoreProperties.getProperty("releaseStorePassword", keystoreProperties.getProperty("storePassword", "android"))
                    keyAlias = keystoreProperties.getProperty("releaseKeyAlias", keystoreProperties.getProperty("keyAlias", "standbykey"))
                    keyPassword = keystoreProperties.getProperty("releaseKeyPassword", keystoreProperties.getProperty("keyPassword", "android"))
                }
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Google Sign-In & GoogleAuthUtil for Google Tasks REST API v1 sync
    implementation("com.google.android.gms:play-services-auth:21.2.0")

    // Stage 2: Coil Compose image loading for StandBy photo frame
    implementation("io.coil-kt:coil-compose:2.7.0")
}
