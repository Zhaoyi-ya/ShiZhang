import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.zhaoyi.shizhang"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.zhaoyi.shizhang"
        minSdk = 33
        targetSdk = 37
        versionCode = 3
        versionName = "3.0"
        buildConfigField("String", "BUILD_DATE", "\"2026-06-19\"")
    }

    signingConfigs {
        create("release") {
            // 签名信息从 local.properties 读取（该文件已 gitignore，不会进入仓库）。
            // 在 local.properties 中补充以下四项后 release 构建才会被签名：
            //   KEYSTORE_FILE=D:/files/zhaoyi.jks
            //   KEYSTORE_PASSWORD=你的密钥库密码
            //   KEY_ALIAS=zhaoyi.tools
            //   KEY_PASSWORD=你的密钥密码
            // 若本地未配置，则 release 仅编译不签名（不影响源码备份与 debug 构建）。
            val props = Properties()
            val propsFile = rootProject.file("local.properties")
            if (propsFile.exists()) {
                propsFile.inputStream().use { props.load(it) }
            }
            val ksFile = props.getProperty("KEYSTORE_FILE")?.let { file(it) }
            val ksPass = props.getProperty("KEYSTORE_PASSWORD")
            val keyPass = props.getProperty("KEY_PASSWORD")
            if (ksFile != null && ksFile.exists() && !ksPass.isNullOrBlank() && !keyPass.isNullOrBlank()) {
                storeFile = ksFile
                storePassword = ksPass
                keyAlias = props.getProperty("KEY_ALIAS", "zhaoyi.tools")
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            // 开启 R8 + 资源裁剪：未压缩时 dex 占 54MB（95% 的包体），
            // 规则见 proguard-rules.pro（JNI 桥、Shizuku 反射、Room 生成类）。
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        // Miuix 0.9.4 以 JVM target 21 编译，其 entry<T> 为 inline 函数，
        // 本模块必须以 21 编译才能内联（否则报 Cannot inline bytecode built with JVM target 21）。
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // Miuix 1.0.9（main 分支）：尚未发布到 Maven，使用从主分支源码本地构建的 AAR。
    // 包含 glass / material 体系；0.9.4 的 Maven 坐标已移除，避免两代类冲突。
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    // 1.0.9 AAR 的外部依赖（AAR 不带 POM，必须显式声明）
    implementation("androidx.navigationevent:navigationevent-compose:1.2.0")
    // Miuix 1.0.9 的 NavDisplay 引用了 lifecycle 2.11 新增的 ViewModelStoreOwnerDefaults，
    // 2.10.0 里没有这个类，会在 Compose attach 时抛 NoClassDefFoundError。
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime:2.11.0")
    implementation("org.jetbrains.compose.material3:material3-window-size-class:1.12.0-alpha03")
    implementation("com.materialkolor:material-color-utilities:6.0.0")
    // 分类图标：Lucide 线性图标（2px 描边/圆角，与 Miuix 风格一致；
    // Miuix 图标集不含餐饮、购物、医疗等生活类目）
    implementation("com.composables:icons-lucide-cmp:2.2.1")

    // 渐进模糊（Progressive blur）：Haze 库，用于设置「模糊样式=渐进」时替换 Miuix 默认毛玻璃
    implementation("dev.chrisbanes.haze:haze:1.7.2")

    // WebDAV 备份：HttpURLConnection 的方法白名单不含 PROPFIND/MKCOL，只能换客户端
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // 自动备份的周期调度
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // 页面层级跳转：Miuix 0.9.4 起导航为自研实现（top.yukonga.miuix.kmp.nav），
    // 取代 0.9.3 里 fork 自 AndroidX navigation3 的 miuix-navigation3-ui。

    implementation("org.jetbrains.compose.runtime:runtime:1.12.0")
    implementation("org.jetbrains.compose.foundation:foundation:1.12.0")
    // Compose Multiplatform 1.12.0 的 material3 包装版本为 1.12.0-alpha03（1.12.0 不存在）
    implementation("org.jetbrains.compose.material3:material3:1.12.0-alpha03")
    // 旧的 Material 图标集已移除：导航/顶栏用 Miuix 原生图标，分类用 Lucide
    implementation("org.jetbrains.compose.ui:ui:1.12.0")
    implementation("org.jetbrains.compose.ui:ui-graphics:1.12.0")
    implementation("org.jetbrains.compose.ui:ui-tooling-preview:1.12.0")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("androidx.room:room-runtime:2.8.3")
    implementation("androidx.room:room-ktx:2.8.3")
    ksp("androidx.room:room-compiler:2.8.3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    debugImplementation("org.jetbrains.compose.ui:ui-tooling:1.12.0")
}

// 输出 APK 文件名带上版本号，便于区分每次构建产物。
// 不直接改 variant API 的 outputFileName（AGP 8 + Kotlin DSL 下与 stdlib `Iterable.all` 有歧义且 API 已不可见），
// 保留 AGP 原始产物路径供构建元数据和安装脚本使用，另存带版本号的发布文件。
afterEvaluate {
    tasks.named("assembleRelease") {
        doLast {
            val vName = android.defaultConfig.versionName ?: "app"
            val outDir = layout.buildDirectory.dir("outputs/apk/release").get().asFile
            val isSigned = android.signingConfigs.getByName("release").storeFile != null
            val suffix = if (isSigned) "" else "-unsigned"
            val src = File(outDir, "app-release$suffix.apk")
            src.copyTo(File(outDir, "shizhang-$vName$suffix.apk"), overwrite = true)
        }
    }
}
