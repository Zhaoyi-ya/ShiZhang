# 拾账 Shizhang

## 本软件为自用，本人仅需要简单的记账功能，这个软件基本满足使用，所以无重大问题不会再更新

记账的 Android 单机工具，主打「截图 / 通知 → 大模型识别 → 自动记账」。识别进度通过小米超级岛 / 实时更新通知展示。

## 功能

- **截图识别，自动记账**：对账单截图，自动识别金额并生成一笔；识别过程中「截图中 / 识别中」进度显示在小米 HyperOS **超级岛**或 Android 实时更新通知上。
- **记账**：收入 / 支出，多分类；截图或通知识别到金额时自动生成一笔；按日分组 + 今日 / 本月汇总；长按多选批量删除。
- **通知识别**：通过通知监听服务读取通知，命中白名单关键词后交由大模型自动记账（需在系统设置中授予「通知使用权」）。
- **MiMo 智能识别**：优先使用小米 MiMo 大模型（已有miclaw内测用户可直接登录小米账号使用，账号信息只会保存本地，不会上传云端），未登录mimo账号时回退到标准 OpenAI 兼容 API。
- **手动导出 / 导入**：支持导出通用 CSV，可导入支付宝、微信或通用 CSV 账单。
- **WebDAV 备份**：支持手动和自动备份，备份可选用口令加密。

## 从码记迁移

拾账使用新的 Android 应用 ID，安装后可与码记并存。账单可用码记导出的通用 CSV 导入，也可在拾账的 WebDAV 设置中填入原来的目录（码记默认使用 `maji`），再选择旧备份恢复。拾账的新备份默认写入 `shizhang` 目录。恢复后，请重新配置识别设置和系统权限。

## 技术栈

| 层级 | 技术 | 版本 |
|------|------|------|
| 语言 | Kotlin | 2.3.20 |
| UI 框架 | JetBrains Compose Multiplatform | 1.11.1 |
| 设计语言 | Miuix（HyperOS） | 0.9.4 |
| 页面跳转 | AndroidX navigation3 + navigationevent | 1.1.4 / 1.1.2 |
| 数据库 | Room + KSP | 2.8.3 |
| 图片加载 | Coil | 2.7.0 |
| 协程 | kotlinx-coroutines-android | 1.9.0 |
| 原生桥接 | Rust（`shizhang_core` cdylib → `libshizhang_core.so`） | reqwest + rustls + tokio |
| 高权限通道 | Shizuku | 13.1.5 |
| 渐进模糊 | Haze | 1.7.2 |

最低 / 目标 / 编译 SDK：33 / 37 / 37；包名 `com.zhaoyi.shizhang`，versionName `3.0`（versionCode 3）。

## 技术原理

- **识别链路**：截图 / 通知文本 → 提示词（代码内置固定，不可用户修改）→ MiMo 会话优先，否则标准 OpenAI 兼容 API → 解析为账单 JSON → 入本地库；识别进度通过超级岛 / 实时更新通知展示。
- **截图能力**：优先走 Shizuku / Root，无高权限时回退到系统媒体投影授权；另有快捷磁贴、音量键无障碍快捷两种触发方式。
- **超级岛**：双后端分发——小米私有 `miui.focus` 协议（HyperOS）与 Android AOSP 推广常驻通知（live_update，API<36 降级为普通常驻通知）；进度 / 记账结果通知在两种模式下行为一致。
- **本地数据**：Room 持久化（`shizhang.db`，版本 1）；识别核心逻辑由 Rust 编译的 `libshizhang_core` 提供（`rust/` 源码）。

## 权限与触发

- **通知使用权**：通知识别所需，系统设置中手动授予。
- **媒体投影**：截图识别所需（系统授权）。
- **无障碍服务**：音量键快捷触发（可选开启）。
- **Shizuku**：获取更高截图权限（可选）。
- **开机自启 / 后台保活**：避免冷启动识别卡顿，需在系统设置中允许自启。

## 构建

环境要求：

- Android SDK（compileSdk 37）+ JDK 21
- Rust 工具链（如需重新编译 `libshizhang_core` 原生库；已编译产物 `app/src/main/jniLibs/arm64-v8a/libshizhang_core.so` 可直接打包）

构建产物：

```bash
./gradlew assembleRelease   # 输出 app/build/outputs/apk/release/shizhang-3.0.apk
```

仓库自带便捷脚本：`build_and_install.bat`（Windows 一键构建+安装到设备）。

## 致谢

以下与 App 内「设置 → 第三方开源许可」页一致，拾账在这些项目的基础上开发：

- [Miuix](https://github.com/compose-miuix-ui/miuix) —— HyperOS / MIUI 设计语言组件库（Apache-2.0）
- [Lucide](https://github.com/lucide-icons/lucide) —— 分类图标的美术资产（ISC）
- [compose-icons](https://github.com/composablehorizons/compose-icons) —— Lucide 图标的 Compose 封装，实际依赖产物（MIT）
- [miuix-skill](https://github.com/limczhh/miuix-skill) —— Miuix 组件用法参考（许可见仓库）
- [BeeCount](https://github.com/TNT-Likely/BeeCount) —— 记账交互参考（自定义许可，见仓库）
- [Maling-Island](https://github.com/SiberiaApp/Maling-Island) —— 超级岛实现参考（AGPL-3.0）
- [SignalDock](https://github.com/jizizr/signaldock) —— 上岛 / Dock 交互参考（GPL-3.0）

## License

GNU GPL-3.0-only
