plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.arian.treasure"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.arian.treasure"
        minSdk = 26
        targetSdk = 35
        // Bump both on every build you publish: the in-app updater compares
        // versionCode with the one in the update manifest.
        versionCode = 4
        versionName = "1.2"
    }

    buildTypes {
        release {
            // androidx.core drags in lifecycle, which drags in the whole of
            // kotlinx-coroutines, for code this app never reaches. Excluding
            // it by hand would be a guess; R8 removes it by knowing.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    androidResources {
        // Vorbis is already compressed; squeezing it again only costs
        // unpacking time. The rest is left to be compressed normally.
        noCompress += listOf("ogg")
    }
}

dependencies {
    // Deliberately short. appcompat was pulling 2.6 MB of dex and 400 KB of
    // resources into a one-screen app, for the single benefit of
    // AppCompatActivity; ComponentActivity does everything needed here.
    // The -ktx variants drag in kotlinx-coroutines -- about 500 classes --
    // for extension functions this app never calls, and androidx.activity
    // brings lifecycle, savedstate and viewmodel along for one permission
    // request the platform can make by itself. Neither is worth it here.
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.webkit:webkit:1.11.0")
}
