plugins {
    alias(libs.plugins.android.application)
}
android {
    namespace = "dev.mooncat.mobile"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.mooncat.mobile"
        minSdk = 24
        targetSdk = 35
        versionCode = 10005
        versionName = "1.0.4-beta"
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
