# 拾账 Shizhang

[下载拾账 v3.2](https://github.com/Zhaoyi-ya/ShiZhang/releases/tag/v3.2) · Android 13 及以上 · 推荐 ARM64 设备

本项目以自用为主，按需维护。

记账的 Android 单机工具，主打「截图 → 大模型识别 → 自动记账」。识别进度通过小米超级岛 / 实时更新通知展示。

## 功能

- **截图识别，自动记账**：对账单截图，自动识别金额并生成一笔；识别过程中「截图中 / 识别中」进度显示在小米 HyperOS **超级岛**或 Android 实时更新通知上。
- **记账**：收入 / 支出，多分类；截图识别到金额时自动生成一笔；按日分组 + 今日 / 本月汇总；长按多选批量删除。
- **智能识别**：支持小米 MiMo 和 OpenAI 兼容接口。识别时会将图片发送给所选服务，请留意截图中的隐私信息。小米账号二次验证优先使用短信。
- **手动导出 / 导入**：支持导出通用 CSV（文件名格式为 `shizhang-YYYYMMDD-HHmm.csv`），可导入支付宝、微信或通用 CSV 账单。
- **云端备份**：支持 WebDAV 和夸克网盘直连，可手动备份、自动备份或从云端恢复。

## 云端备份

在「设置 → 云端备份」中选择服务。切换服务后，请重新开启自动备份。

- **WebDAV**：填写服务地址、用户名、密码及目录，默认目录为 `shizhang`。使用 OpenList 时可选择 Stream 上传。
- **夸克网盘**：在「夸克网盘配置」中粘贴自己的网页版 Cookie，指定网盘根目录下的文件夹，无需部署 OpenList 或挂载 WebDAV。使用非官方网页接口，登录失效时需重新填写 Cookie。请勿将 Cookie 发给他人或贴在 Issue 中。

建议先点「立即备份」，再到「从云端还原」检查文件列表。自动备份可选每天、每 3 天、每周、每两周或每 30 天，由 Android 调度。支持仅在非计费网络执行、仅在账单变化时上传。夸克目录刷新有延迟时，拾账会复查原文件，减少重复上传。

每份备份包含完整账单，不含账号凭据和应用设置。远端保留最近 30 份拾账备份。**恢复会覆盖当前账单**，拾账会先在本地保留一份回滚副本。多台设备之间不会自动合并账单。

## 凭据与备份加密

- **本机凭据**：使用 Android Keystore 和 AES-256-GCM 保护 API Key、小米登录会话、WebDAV 连接信息、夸克 Cookie 和备份口令。升级后会尝试迁移旧配置。
- **云端文件**：需要在对应服务中单独设置备份口令。留空时新备份为明文 JSON。请另行妥善保存口令，换机恢复加密备份时仍需输入原口令。
- **OMK 用户**：建议保持拾账的托管状态不变。实测在托管时保存的凭据，取消托管后可能无法解密，恢复原托管状态后可再次读取。遇到密钥访问提示时，先恢复原环境并重启应用，避免清除应用数据或重置密钥。

## 从码记迁移

拾账使用新的 Android 应用 ID，安装后可与码记并存。账单可用码记导出的通用 CSV 导入，也可在拾账的「云端备份 → WebDAV」设置中填入原来的目录（码记默认使用 `maji`），再选择旧备份恢复。拾账的新备份默认写入 `shizhang` 目录。恢复后，请重新配置识别设置和系统权限。

## 技术栈

| 层级 | 技术 | 版本 |
|------|------|------|
| 语言 | Kotlin | 2.5.0 |
| UI 框架 | JetBrains Compose Multiplatform | 1.13.0 |
| 设计语言 | Miuix（HyperOS） | 0.9.5-rc06 |
| 页面跳转 | Miuix Nav + AndroidX NavigationEvent | 0.9.5-rc06 / 1.2.0 |
| 数据库 | Room + KSP | 2.8.3 |
| 图片加载 | Coil | 2.7.0 |
| 协程 | kotlinx-coroutines-android | 1.9.0 |
| 原生桥接 | Rust（`shizhang_core` cdylib → `libshizhang_core.so`） | reqwest + rustls + tokio |
| 高权限通道 | Shizuku | 13.1.5 |
| 渐进模糊 | Haze | 1.7.2 |

最低 / 目标 / 编译 SDK：33 / 37 / 37.2；包名 `com.zhaoyi.shizhang`，versionName `3.2`（versionCode 5）。

## 技术原理

- **识别链路**：截图 → 提示词（代码内置固定，不可用户修改）→ MiMo 会话优先，否则标准 OpenAI 兼容 API → 解析为账单 JSON → 入本地库；识别进度通过超级岛 / 实时更新通知展示。
- **截图能力**：优先走 Shizuku / Root，无高权限时回退到系统媒体投影授权；另有快捷磁贴、音量键无障碍快捷两种触发方式。
- **通知样式**：可选小米超级岛、Live Update（Android 16 及以上）或普通通知。
- **本地数据**：Room 持久化（`shizhang.db`，版本 1）；识别核心逻辑由 Rust 编译的 `libshizhang_core` 提供（`rust/` 源码）。

## 权限与触发

- **媒体投影**：截图识别所需（系统授权）。
- **无障碍服务**：音量键快捷触发（可选开启）。
- **Shizuku**：获取更高截图权限（可选）。
- **开机自启 / 后台保活**：避免冷启动识别卡顿，需在系统设置中允许自启。

## 构建

环境要求：

- Android SDK Platform 37.2 + JDK 21
- Rust 工具链（如需重新编译 `libshizhang_core` 原生库；已编译产物 `app/src/main/jniLibs/arm64-v8a/libshizhang_core.so` 可直接打包）

构建产物：

```bash
./gradlew assembleRelease
```

发布包位于 `app/build/outputs/apk/release/`。配置发布签名时生成 `shizhang-3.2.apk`，未配置时生成 `shizhang-3.2-unsigned.apk`。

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
