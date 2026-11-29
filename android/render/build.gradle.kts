// 砚 Inkpad · render 库模块（渲染层：CanvasView / TileLayer / TileCache）
// 依赖 canvas（算法层：CanvasPoint、视口/包围盒等纯逻辑）与 contract（仓储接口）。
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.inkpad.render"
    compileSdk = 34

    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":canvas"))
    implementation(project(":contract"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
}
