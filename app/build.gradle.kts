import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Optional release signing: put keystore.properties (storeFile, storePassword, keyAlias, keyPassword)
// next to settings.gradle.kts. Without it the release build is left unsigned.
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}

android {
    namespace = "com.pixeltune"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.pixeltune"
        minSdk = 30
        targetSdk = 37
        versionCode = 11
        versionName = "1.6.0"
        // Phones are ARM; leaving out x86 halves the size of the bundled TLS library.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // BouncyCastle's message bundles and OSGi metadata aren't used on Android.
        resources.excludes += listOf("org/bouncycastle/**/*.properties", "META-INF/versions/9/OSGI-INF/**")
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // ./gradlew :app:testDebugUnitTest -Pscreenshots writes the screens to build/outputs/screenshots.
            if (providers.gradleProperty("screenshots").isPresent) {
                test.systemProperty("pixeltune.screenshots", "true")
                test.jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
            } else {
                test.exclude("**/*ScreenshotTest*")
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.material.icons.extended)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.libadb.android)
    implementation(libs.conscrypt.android)
    implementation(libs.bcpkix)
    implementation(libs.bcprov)
    implementation(libs.work.runtime)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
