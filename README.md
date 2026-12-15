# 拾账 Shizhang

一款以截图记账为主的 Android 应用。付款后可以直接识别当前屏幕，也可以从相册导入多笔账单，逐笔核对后再保存。账本保存在手机上，云端备份按需开启。

**[下载最新版 APK](https://github.com/Zhaoyi-ya/ShiZhang/releases/latest)** · [查看更新记录](https://github.com/Zhaoyi-ya/ShiZhang/releases) · Android 13 及以上，推荐 ARM64 设备

在发布页的 **Assets** 中选择以 `.apk` 结尾的文件。项目以自用为主，按需维护。

## 第一次记账

想先试试手动记账，可以直接在「记账」页添加收支，无需配置模型。要识别图片，先打开「设置 → 大模型配置」，登录小米 MiMo，或选择「OpenAI 兼容」并填写 API 地址、模型名称和 API Key。图片识别需要支持图片输入的模型。

| 你想做什么 | 操作 | 账单何时保存 |
| --- | --- | --- |
| 付款后马上记账 | 在系统控制中心添加「拾账识别」磁贴，停留在支付结果页时点按磁贴 | 识别成功后自动入账 |
| 整理已有截图或跨日长账单 | 点「记账」页右上角的相册按钮选图，或从其他应用分享一张图片到拾账 | 识别后逐笔核对，确认一笔保存一笔 |
| 导入历史账单 | 在「设置 → 导入账单」选择支付宝 CSV、微信 XLSX 或通用 CSV | 按所选格式批量导入 |

相册识别时可以点「后台识别」，切换到其他应用。收到待核对通知后，点通知回到拾账。**未确认的账单只暂存在内存中**，进程被系统清理后需要重新识别。

### 截图和通知

- **截图授权**　没有 Shizuku 或 Root 时，按系统提示授权屏幕捕获。只从相册选图无需屏幕捕获权限。
- **音量键快捷方式**　在「设置 → 权限检查」中借助 Shizuku 或 Root 配置「无障碍快捷方式」，同时按住音量加减键约 2 秒触发识别。
- **进度通知**　在「设置 → 通知样式」选择小米超级岛、Live Update（Android 16 及以上）或普通通知。收不到提醒时，先到「权限检查」确认通知和后台运行权限。

## 查看和整理账单

- **记账**　按日查看收支，搜索或编辑账单，长按进入多选后可批量删除。
- **报表**　查看分类构成、收支结余、日均支出以及与上一期的变化。
- **问问**　可以问「这个月餐饮花了多少？」再追问「上个月呢？」。模型支持工具调用时，还可以用自然语言新增、修改或删除账单。
- **导出**　在「设置 → 导出数据」将全部账单保存为通用 CSV。导出的文件未加密，请妥善保管。

## 云端备份与换机

打开「设置 → 云端备份」，在「备份服务」中选择一种方式。

| 服务 | 配置方法 |
| --- | --- |
| WebDAV | 在「配置服务端」填写地址、用户名、密码和目录。默认目录为 `shizhang`，使用 OpenList 时可选择 Stream 上传。 |
| 夸克网盘 | 在「夸克网盘配置」粘贴自己的网页版 Cookie，填写网盘根目录下的单层文件夹名。可直接连接，无需挂载 WebDAV。夸克使用非官方网页接口，登录过期后需重新填写 Cookie。 |

1. **决定是否加密。** 如需加密，请在第一次上传前打开「加密设置」并设置口令。留空时新备份为明文 JSON。请另行保存口令，换机恢复时需要输入备份当时的口令。
2. **验证首次备份。** 点「立即备份」，再打开「从云端还原」查看文件列表。夸克目录可能延迟刷新，稍后重试时拾账会先复查原文件。
3. **按需开启自动备份。** 可选择周期，并限制为仅在非计费网络或账单变化时备份。实际执行时间由 Android 调度。切换备份服务后需重新开启自动备份。

每份备份包含完整账单，不含应用设置或登录凭据。远端保留最近 30 份拾账备份。

> [!WARNING]
> **从云端还原会覆盖当前账本，不会合并两台设备的账单。** 恢复前拾账会在本机保存一份快照。选错文件时，请在再次恢复前点「回滚到恢复前」。回滚也会覆盖当前账本。

<details>
<summary>从旧版「码记」迁移</summary>

拾账与码记可以同时安装。可将码记导出的通用 CSV 导入拾账，或在 WebDAV 配置中填写码记原来的目录（默认为 `maji`），从云端还原旧备份。迁移后需重新配置模型和系统权限。

</details>

## 隐私与本机凭据

图片识别会将图片发送给所选模型服务。「问问」会发送问题、对话上下文和回答所需的查询结果。分享截图前请留意其中的个人信息。

拾账使用 Android Keystore 和 AES-256-GCM 保护本机保存的 API Key、小米登录会话、WebDAV 凭据、夸克 Cookie 和备份口令。云端备份文件是否加密由「加密设置」单独控制。请勿在 Issue 或截图中公开凭据。

<details>
<summary>使用 OMK 后提示「无法访问本机密钥」怎么办？</summary>

切换拾账的托管状态可能导致原有凭据无法解密。请先恢复保存凭据时的托管状态，再重启拾账。排查期间请勿清除应用数据或重置密钥。

</details>

## 从源码构建

准备 JDK 21 和 Android SDK Platform 37.2，在项目根目录运行 Gradle Wrapper。

| 平台 | 调试包 | 发布包 |
| --- | --- | --- |
| Windows PowerShell | `.\gradlew.bat :app:assembleDebug` | `.\gradlew.bat :app:assembleRelease` |
| macOS / Linux | `./gradlew :app:assembleDebug` | `./gradlew :app:assembleRelease` |

APK 输出到 `app/build/outputs/apk/` 下的 `debug/` 或 `release/`。未配置发布签名时，调试包使用默认调试密钥，发布包未签名。如需签名，请按 [应用构建配置](app/build.gradle.kts) 在根目录的 `local.properties` 中配置自己的密钥，勿提交该文件或签名密钥。

界面使用 Kotlin、Compose 和 Miuix，账单存储使用 Room。依赖版本见 [项目构建配置](build.gradle.kts) 和 [应用构建配置](app/build.gradle.kts)。仓库已包含 ARM64 的 `libshizhang_core.so`，常规打包无需重新编译 [Rust 模块](rust/)。

## 致谢与许可

- 界面与图标：[Miuix](https://github.com/compose-miuix-ui/miuix)、[Lucide](https://github.com/lucide-icons/lucide)、[compose-icons](https://github.com/composablehorizons/compose-icons)
- 交互与实现参考：[miuix-skill](https://github.com/limczhh/miuix-skill)、[BeeCount](https://github.com/TNT-Likely/BeeCount)、[Maling-Island](https://github.com/SiberiaApp/Maling-Island)、[SignalDock](https://github.com/jizizr/signaldock)

拾账采用 [GNU GPL-3.0-only](LICENSE) 许可。
