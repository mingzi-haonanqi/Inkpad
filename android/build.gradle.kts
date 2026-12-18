// 砚 Inkpad · 根构建脚本
// 统一版本号，供 app 与各库模块复用。
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("com.android.library") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21" apply false
    id("com.google.devtools.ksp") version "2.1.21-2.0.1" apply false
}

// 集中版本号（单点维护）
ext {
    val room = "2.7.1"
    val zstd = "1.5.6-9"
    val coroutines = "1.8.1"
    set("roomVersion", room)
    set("zstdVersion", zstd)
    set("coroutinesVersion", coroutines)
}
