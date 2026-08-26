# 默认空的 ProGuard/R8 规则。
# 当前 release 构建 isMinifyEnabled = false，R8 不执行，此文件仅用于满足 build.gradle.kts 的 proguardFiles 引用。
# 若后续开启混淆，请在此补充 keep 规则（尤其 JNI/Rust 桥、反射、序列化相关类）。
