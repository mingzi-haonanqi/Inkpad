// 砚 Inkpad · app 模块构建脚本
// Room + KSP + zstd-jni + kotlinx-coroutines。
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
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

        // 仪器测试 runner（androidTest 使用 @RunWith(AndroidJUnit4::class)，
        // 必须指定 AndroidJUnitRunner，否则默认 InstrumentationTestRunner 无法发现测试）
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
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

    testImplementation("junit:junit:4.13.2")

    // 仪器测试（androidTest）：Room 落库单测在真机/模拟器上跑
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:core:1.5.0")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.room:room-testing:2.7.1")
}
