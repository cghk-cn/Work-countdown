plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.lapoxa.workcountdown"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.lapoxa.workcountdown"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "1.4"
    }

    signingConfigs {
        // 項目內置 debug keystore（storepass/keypass = android），唔寫去 ~/.android
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // 唔將依賴資訊 blob 放入 APK
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // 零第三方依賴（唔加 junit、唔加 AndroidX）
}

// 零依賴純 Kotlin 邊界測試 task（經 JavaExec 直接行 ShiftCalculatorTestKt.main）
tasks.register<JavaExec>("runShiftTests") {
    group = "verification"
    description = "Run zero-dependency ShiftCalculator boundary tests"
    dependsOn("compileDebugKotlin", "compileDebugUnitTestKotlin")
    mainClass.set("com.lapoxa.workcountdown.ShiftCalculatorTestKt")
    classpath(
        tasks.named("compileDebugKotlin").map { it.outputs.files },
        tasks.named("compileDebugUnitTestKotlin").map { it.outputs.files },
        configurations.named("debugUnitTestRuntimeClasspath"),
    )
}

tasks.register<JavaExec>("runVersionTests") {
    group = "verification"
    description = "Run zero-dependency VersionComparator boundary tests"
    dependsOn("compileDebugKotlin", "compileDebugUnitTestKotlin")
    mainClass.set("com.lapoxa.workcountdown.VersionComparatorTestKt")
    classpath(
        tasks.named("compileDebugKotlin").map { it.outputs.files },
        tasks.named("compileDebugUnitTestKotlin").map { it.outputs.files },
        configurations.named("debugUnitTestRuntimeClasspath"),
    )
}
