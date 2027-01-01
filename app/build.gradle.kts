import java.util.Properties

plugins { id("com.android.application") }

// The signing key stays outside the project: ~/.salon-signing/key.properties
val signing = File(System.getProperty("user.home"), ".salon-signing/key.properties")

android {
    namespace = "fr.salon.tv"
    compileSdk = 37
    defaultConfig {
        applicationId = "fr.salon.tv"
        minSdk = 30
        targetSdk = 36
        versionCode = 3
        versionName = "1.2"
        ndk { abiFilters += "armeabi-v7a" }
    }
    androidResources { localeFilters += listOf("en", "fr") }
    buildFeatures { buildConfig = true }
    signingConfigs {
        if (signing.exists()) create("release") {
            val p = Properties().apply { signing.inputStream().use(::load) }
            storeFile = File(signing.parentFile, p.getProperty("file"))
            storePassword = p.getProperty("password")
            keyAlias = p.getProperty("alias")
            keyPassword = p.getProperty("password")
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation("androidx.webkit:webkit:1.18.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.test:core:1.7.0")
}
