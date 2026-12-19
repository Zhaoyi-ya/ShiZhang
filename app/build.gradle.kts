import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.zhaoyi.shizhang"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.zhaoyi.shizhang"
        minSdk = 33
        targetSdk = 37
        versionCode = 13
        versionName = "4.1"
    }

    signingConfigs {
        create("release") {
            // 签名信息从 local.properties 读取（该文件已 gitignore，不会进入仓库）。
            // 在 local.properties 中补充以下四项后 release 构建才会被签名：
            //   KEYSTORE_FILE=/path/to/release.jks
            //   KEYSTORE_PASSWORD=你的密钥库密码
            //   KEY_ALIAS=release
            //   KEY_PASSWORD=你的密钥密码
            // 缺少发布签名时，release 生成未签名 APK，debug 使用 Android 默认调试密钥。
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

    val releaseSigning = signingConfigs.getByName("release").takeIf { it.storeFile != null }

    buildTypes {
        release {
            // 开启 R8 + 资源裁剪：未压缩时 dex 占 54MB（95% 的包体），
            // 规则见 proguard-rules.pro（JNI 桥、Shizuku 反射、Room 生成类）。
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = releaseSigning
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            releaseSigning?.let { signingConfig = it }
        }
    }

    compileOptions {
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
    val miuixVersion = "0.9.5-rc06"
    val composeVersion = "1.13.0"

    implementation("top.yukonga.miuix.kmp:miuix-ui-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-icons-symbol-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-material-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-glass-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-nav-android:$miuixVersion")

    // Miuix 的 NavDisplay、菜单和弹层都从 ComponentActivity 获取系统返回事件。
    // 显式依赖支持 NavigationEventDispatcher 的版本，避免传递依赖变化导致回退。
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.navigationevent:navigationevent-compose:1.2.0")
    // 分类图标：Lucide 线性图标（2px 描边/圆角，与 Miuix 风格一致；
    // Miuix 图标集不含餐饮、购物、医疗等生活类目）
    implementation("com.composables:icons-lucide-cmp:2.2.1")

    // WebDAV 备份：HttpURLConnection 的方法白名单不含 PROPFIND/MKCOL，只能换客户端
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // 自动备份的周期调度
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    implementation("org.jetbrains.compose.runtime:runtime:$composeVersion")
    implementation("org.jetbrains.compose.foundation:foundation:$composeVersion")
    implementation("org.jetbrains.compose.material3:material3:$composeVersion")
    implementation("org.jetbrains.compose.ui:ui:$composeVersion")
    implementation("org.jetbrains.compose.ui:ui-graphics:$composeVersion")
    implementation("org.jetbrains.compose.ui:ui-tooling-preview:$composeVersion")

    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")

    implementation("androidx.room:room-runtime:2.8.3")
    implementation("androidx.room:room-ktx:2.8.3")
    ksp("androidx.room:room-compiler:2.8.3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    debugImplementation("org.jetbrains.compose.ui:ui-tooling:$composeVersion")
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
