// 砚 Inkpad · canvas 库模块（算法层，纯计算，无 Android 依赖）
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.inkpad.canvas"
    compileSdk = 34

    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":contract"))
    testImplementation("junit:junit:4.13.2")
    // 一致性测试解析共享向量 JSON。源码层未用 org.json（canvas 为纯计算），
    // 但测试依赖 Android 的 org.json stub 会在 JVM 单测运行时报 "not mocked"，
    // 故引入纯 JVM 的 org.json 官方实现（同名包覆盖 Android stub）。
    testImplementation("org.json:json:20231013")
}
