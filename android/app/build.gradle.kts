import java.util.Properties

plugins {
    id("com.android.application")
    // Older Flutter templates need this; newer ones apply Kotlin automatically (applying twice is harmless).
    id("kotlin-android")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

android {
    namespace = "com.example.net_switch"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = flutter.ndkVersion

    defaultConfig {
        applicationId = "com.shreeyanshjanu.networktile"
        minSdk = maxOf(24, flutter.minSdkVersion)
        targetSdk = 36
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        getByName("release").java.srcDir("src/store/kotlin")
        maybeCreate("profile").java.srcDir("src/store/kotlin")
    }

    val keyFile = rootProject.file(providers.environmentVariable("NETWORK_TILE_SIGNING").orElse("key.properties").get())
    if (keyFile.isFile) {
        val credentials = Properties().apply { keyFile.inputStream().use { load(it) } }
        signingConfigs.create("upload") {
            storeFile = keyFile.parentFile.resolve(credentials.getProperty("storeFile"))
            storePassword = credentials.getProperty("storePassword")
            keyAlias = credentials.getProperty("keyAlias")
            keyPassword = credentials.getProperty("keyPassword")
            require(!storePassword.isNullOrBlank() && !keyAlias.isNullOrBlank() && !keyPassword.isNullOrBlank())
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("upload")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// `kotlinOptions {}` is an error on Kotlin 2.2+, so use compilerOptions (matches the Flutter template).
kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
}

// Preserve the USB installation and its existing Quick Settings tile.
androidComponents.onVariants(androidComponents.selector().withBuildType("debug")) {
    it.applicationId.set("com.example.net_switch")
}
