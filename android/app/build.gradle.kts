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

    // Room
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // zstd 压缩
    implementation("com.github.luben:zstd-jni:1.5.6-9")

    // 协程
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")

    // 仪器测试（androidTest）：Room 落库单测在真机/模拟器上跑
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:core:1.5.0")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.room:room-testing:2.6.1")
}
