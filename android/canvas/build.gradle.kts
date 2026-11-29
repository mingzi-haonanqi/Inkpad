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
}
