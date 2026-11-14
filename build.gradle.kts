plugins {
    // Miuix 0.9.4 依赖 Compose 1.12.0，其 AAR 元数据要求 AGP >= 9.1.0。
    // AGP 9.1.x 的最低 Gradle 要求为 9.3.1（当前 wrapper 正好是 9.3.1）。
    id("com.android.application") version "9.1.1" apply false
    // Compose 1.12.0 对应 Kotlin 2.4.x；KSP 2.3.13 内部绑定 kotlin-stdlib 2.4.0。
    id("org.jetbrains.kotlin.android") version "2.4.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0" apply false
    id("org.jetbrains.compose") version "1.12.0" apply false
    id("com.google.devtools.ksp") version "2.3.13" apply false
}
