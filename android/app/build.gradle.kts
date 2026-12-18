// 砚 Inkpad · app 模块构建脚本
// Room + KSP + zstd-jni + kotlinx-coroutines。
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.inkpad.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.inkpad.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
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
}

// Room 导出 schema（配合 @Database(exportSchema = true)），
// 产物落在 app/schemas，随版本演进做迁移对比。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":canvas"))
    implementation(project(":contract"))
    implementation(project(":render"))

    // Jetpack Compose（BOM 统一版本）
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Room 2.7（room-ktx 已合并进 runtime；配合 sqlite-bundled 提供带 FTS5 的 SQLite）
    implementation("androidx.room:room-runtime:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")

    // 捆绑 SQLite（自带 FTS5 模块，系统 SQLite 不保证有 fts5）
    implementation("androidx.sqlite:sqlite-bundled:2.5.1")

    // zstd 压缩（Android 需用 AAR 版本，含 arm64-v8a 等 Android ABI 原生库；
    // 纯 jar 只含 linux/win/darwin 的 so，真机加载会 UnsatisfiedLinkError）
    implementation("com.github.luben:zstd-jni:1.5.6-9@aar")

    // 协程
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
