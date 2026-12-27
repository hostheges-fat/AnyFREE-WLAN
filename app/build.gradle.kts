plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("app.cash.paparazzi")
}

android {
    namespace = "com.anyfree.wlan"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.anyfree.wlan"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "2026.1227.rag"
        // 个人手机是 arm64；只打一个架构，libbox 体积直接少四分之三
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    packaging {
        jniLibs {
            // WireGuard 内核 .so 安装时解出，GoBackend 才加载得到
            useLegacyPackaging = true
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    debugImplementation("androidx.compose.ui:ui-tooling")
    // WireGuard 官方 tunnel 库（Apache-2.0）：GoBackend 用户态内核
    implementation("com.wireguard.android:tunnel:1.0.20250531")
    // sing-box 三合一内核（GPL-3.0-or-later）。AAR 115MB 不进仓库，
    // scripts/fetch-libbox.sh 按固定版本下载校验后放这里。
    implementation(files("libs/libbox.aar"))
    implementation(project(":core"))
    // 本地 CA/叶子证书签发（安卓自带 BC 被裁剪）；桌面端同库可复用
    implementation("org.bouncycastle:bcprov-jdk18on:1.77")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.77")
    testImplementation("junit:junit:4.13.2")
}
