// 砚 Inkpad · 根构建脚本
// 统一版本号，供 app 与各库模块复用。
plugins {
    // 版本在 app 模块声明；此处只做统一仓库与版本变量
}

// 集中版本号（单点维护）
ext {
    val room = "2.6.1"
    val zstd = "1.5.6-9"
    val coroutines = "1.8.1"
    set("roomVersion", room)
    set("zstdVersion", zstd)
    set("coroutinesVersion", coroutines)
}
