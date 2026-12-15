plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// CI 에서만 넣어 주는 값: 서명 키(비밀값)와 빌드 번호
val keystorePath: String? = System.getenv("PENMEMO_KEYSTORE")
val keystorePass: String? = System.getenv("PENMEMO_KEYSTORE_PASS")
val buildNumber: Int = (System.getenv("VERSION_CODE") ?: "1").toIntOrNull() ?: 1

android {
    namespace = "kr.penmemo"
    compileSdk = 35

    defaultConfig {
        applicationId = "kr.penmemo.app"
        minSdk = 29
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
    }

    signingConfigs {
        if (keystorePath != null && keystorePass != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = keystorePass
                keyAlias = "penmemo"
                keyPassword = keystorePass
                storeType = "pkcs12"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.graphics:graphics-core:1.0.4")
    implementation("androidx.input:input-motionprediction:1.0.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
