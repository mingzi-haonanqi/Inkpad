// 砚 Inkpad · Android 工程设置
// 模块：app（唯一应用模块），依赖 canvas / contract 两个库模块。
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "Inkpad"
include(":app")
include(":canvas")
include(":contract")
include(":render")
