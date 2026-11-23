# ===== 拾账 R8 / ProGuard 规则 =====
# 只在 release（isMinifyEnabled = true）生效。原则：只保留"靠字符串反射访问"的东西，
# 其余交给 R8 裁剪 —— Compose / Miuix / Room 的 AAR 都自带 consumer 规则。

# ---- JNI：Rust 桥 ----
# Rust 侧导出符号形如 Java_com_zhaoyi_shizhang_island_RustBridge_callMiclawNative，
# 类名或方法名一旦被改写，dlopen 后必然 UnsatisfiedLinkError。
-keep class com.zhaoyi.shizhang.island.RustBridge { *; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }

# ---- Shizuku ----
# 截图与无障碍快捷方式都通过 getDeclaredMethod("newProcess", …) 反射调用隐藏 API，
# 方法被裁剪或改名会直接失效（且只在真机走到那条路时才暴露）。
-keep class rikka.shizuku.** { *; }
-keepclassmembers class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**

# ---- Room ----
# 运行时按 "AppDatabase_Impl" 反射加载生成类。
-keep class com.zhaoyi.shizhang.data.AppDatabase_Impl { *; }
-keep class * extends androidx.room.RoomDatabase { <init>(); }

# ---- 其他 ----
-dontwarn kotlinx.coroutines.**
-dontwarn org.jetbrains.annotations.**
# 保留行号，崩溃栈仍可读；体积代价可忽略
-keepattributes SourceFile,LineNumberTable
