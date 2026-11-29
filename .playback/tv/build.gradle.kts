plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

// Input: Signing environment. Output: Optional credentials. Goal: Sign release builds. Description: Blank or missing values select debug signing.
val releaseSigning = listOf(
    "MOVIE_SHELF_TV_KEYSTORE", "MOVIE_SHELF_TV_STORE_PASSWORD",
    "MOVIE_SHELF_TV_KEY_ALIAS", "MOVIE_SHELF_TV_KEY_PASSWORD"
).map { providers.environmentVariable(it).orNull.orEmpty() }

android {
    namespace = "com.movieshelf.tv"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.movieshelf.tv"
        minSdk = 26
        targetSdk = 35
        versionCode = 503
        versionName = "0.5.3"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    signingConfigs {
        if (releaseSigning.all { it.isNotBlank() }) {
            create("environment") {
                storeFile = file(releaseSigning[0])
                storePassword = releaseSigning[1]
                keyAlias = releaseSigning[2]
                keyPassword = releaseSigning[3]
            }
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.findByName("environment") ?: signingConfigs.getByName("debug") }
    }
}

// Input: Android release variant. Output: Versioned APK filename. Goal: Name the sideload artifact. Description: One APK, with no splits.
extensions.getByType<com.android.build.gradle.AppExtension>().applicationVariants.all {
    if (buildType.name == "release") {
        // Input: Variant version. Output: Release label. Goal: Use the APK manifest version in its filename. Description: Set in defaultConfig.
        val releaseVersion = versionName
        outputs.all {
            (this as com.android.build.gradle.api.ApkVariantOutput).outputFileName = "MovieShelfTV-$releaseVersion.apk"
        }
    }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.foundation:foundation:1.7.8")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    implementation("com.google.code.gson:gson:2.10")
}
