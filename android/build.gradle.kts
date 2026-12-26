buildscript {
    repositories { google(); mavenCentral() }
    // AGP 自带的 Kotlin 版本较旧，这里统一到与 Compose 编译器插件相同的版本。
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
