import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

/**
 * Gmail OAuth 的 Android client ID 不是密钥，但不能提交进仓库：它绑定包名 + 签名 SHA-1。
 * local.properties 里写 `gmail.clientId=<id>.apps.googleusercontent.com`，或用同名环境变量。
 * 没配置时保持空串，App 仍能编译，Gmail 页面会提示先配置。
 *
 * 自定义 scheme 必须静态声明在 manifest 里，所以 client ID 是构建期输入；改完要重新安装。
 * 格式：com.googleusercontent.apps.<client-id 前缀>:/oauth2redirect
 */
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.reader()?.use { load(it) }
}
val gmailClientId: String = (
    localProperties.getProperty("gmail.clientId")
        ?: System.getenv("GMAIL_CLIENT_ID")
        ?: ""
    ).trim()
val gmailRedirectScheme: String = gmailClientId
    .removeSuffix(".apps.googleusercontent.com")
    .takeIf { it.isNotEmpty() && gmailClientId.endsWith(".apps.googleusercontent.com") }
    ?.let { "com.googleusercontent.apps.$it" }
    ?: "com.yty.localagent.oauth.placeholder"

android {
    namespace = "com.yty.localagent"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.yty.localagent"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "GMAIL_OAUTH_CLIENT_ID", "\"$gmailClientId\"")
        manifestPlaceholders["appAuthRedirectScheme"] = gmailRedirectScheme

        // litertlm AAR 只带 arm64-v8a / x86_64 的 liblitertlm_jni.so。
        // 不过滤会产出 32 位 APK，装上去能启动但加载模型时必然失败。
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp {
    // 导出 schema，后续加字段时才能写有依据的 Migration。
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.litertlm.android)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.appauth)
    implementation(libs.gson)
    implementation(libs.okhttp)
    ksp(libs.androidx.room.compiler)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
