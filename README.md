# G music

极简、零第三方依赖的 Android 音乐播放器（Java 8 + 原生 C/JNI），主打 **母带级 64-bit 音频管线、自研 UAC 1.0/2.0 硬件独占直驱、影院级横屏 CD 声波可视化、桌面悬浮歌词、免 VPN 双源歌词与油管/B站无感双源听歌**。

- **包名**：`cn.pulse.player`（当前版本 `0.45` / `versionCode 45`）
- **系统支持**：Android 8.0 – Android 15（`minSdk 26` / `targetSdk 35`，含 16KB 页对齐原生库）
- **依赖体积**：0 第三方运行时库，纯 Android Framework + 自研 `libgmusic_uac.so`

## 界面展示

> 欢迎将竖屏主界面与横屏影院模式截图放到 `docs/` 目录后取消下方注释展示：
>
> ```markdown
> | 竖屏主界面 | 横屏影院专注模式 |
> | :---: | :---: |
> | ![竖屏主界面](docs/portrait.png) | ![横屏影院模式](docs/landscape.png) |
> ```

## 核心特性

| 模块 | 亮点说明 |
| --- | --- |
| **Hi-Fi 音频与硬件直驱** | 自研 [`libgmusic_uac.so`](jni/gmusic_uac.c) 绕过 Android `AudioFlinger` 与 48kHz 重采样，完整支持 UAC 1.0/2.0 异步显式时钟反馈；同采样率零重采样直出，跨采样率采用 512 相位 LUT 的 8-Tap Blackman-Sinc 重采样与二阶噪声整形 TPDF 抖动。 |
| **64-bit 母带调音台** | [`HiFiDsp.java`](src/cn/pulse/player/HiFiDsp.java) 内置纯 Bit-Perfect 直通、森海 IE 200 / TRN 美人鱼 / 蓝牙智能增强等预设，支持 62Hz / 1.45kHz / 11.5kHz 三段微调、135Hz 以下低频单声道锚定的 M/S 声场与慢速 RMS 跨曲响度均衡。 |
| **音频可视化与封面系统** | 竖屏支持通透暗黑毛玻璃控制栏、超细可拖动 [`SlimProgressBar`](src/cn/pulse/player/SlimProgressBar.java)、后台异步模糊封面背景、旋转唱片与动态取色；双击进入横屏影院模式（旋转 CD + 72 槽放射点阵光环 + 左右对称声波翼）。 |
| **外部歌单批量导入** | 一键粘贴**网易云歌单 / 网易云个人主页全部歌单 / QQ 音乐 / 酷我 / B站收藏夹**链接，或粘贴**汽水/酷狗/Apple Music/截屏提字**歌单文本，2 秒导入几百首歌；播放时按精确时长自动在油管 + B站双源匹配原版音轨并持久缓存，支持曲尾静默预匹配与一键换音源。 |
| **双源找歌与无感切源** | 并发搜索 YouTube + B站（支持无限翻页与音乐优先排序），开不开 VPN 均可按时长/版本自动跨源回退播放同一首收藏；内置猜你喜欢私人电台与本地 FLAC/MP3/WAV 导入。 |
| **歌词与后台保活** | 网易云公开词库（免 VPN 双语）+ LRCLIB 并行竞速，支持手动搜词换词、每曲 ±0.5s 微调与可锁定触摸穿透的桌面悬浮歌词；内置五重切后台保活机制与暂停原因诊断。 |
| **多端同步与双人一起听** | 端到端 AES-256-GCM 加密的 LWW-CRDT 双向同步（支持 WebDAV）与 10 位高熵随机传歌/房间暗号，支持异地跨网秒级同频与心跳互动气泡。 |

## 0.45 最新更新

- **外部音乐软件歌单批量导入**：在「歌单」「找歌」和「更多 → 导入其他软件歌单」中直接粘贴 **网易云歌单/个人主页链接、QQ 音乐、酷我、B站收藏夹链接**，或粘贴 **汽水/酷狗/Apple Music/相册截屏提字** 文本，几百首歌 1–2 秒整单导入；播放时按精确时长自动双源匹配原版音轨、提前静默预解析下一首，并支持歌词页一键「切换音源版本」以及同步/传歌/下载。

## 0.44 修复回顾

- **修复定时停止播放弹窗与渐弱引擎**：解决原 `AlertDialog` 同时使用 `setMessage + setItems` 导致选项完全不显示的问题，重构为支持 8 档快捷定时（播完本首 / 5–90 分钟）+ `1–480` 分钟自定义输入 + 主界面实时倒计时胶囊条的新面板；同时修复到期瞬间增益提前复位引起的音量回弹与最后 30 秒高频刷新通知栏问题。

## 0.43 优化回顾

- **主界面视觉升级**：引入统一矢量图标集、通透暗黑毛玻璃胶囊按钮、居中强调圆形播放键、与横屏一致的超细可拖动 `SlimProgressBar`（联动封面动态取色），修复歌名视觉左偏，并将 14 项「更多」平铺菜单重构为 4 分组双列底部面板（[`MoreMenuSheet.java`](src/cn/pulse/player/MoreMenuSheet.java)）。
- **三项性能优化**：`HiResPlayer` 8-Tap Sinc 重采样升级为 512 相位预计算 LUT（实时音频线程零堆分配/零三角函数计算）；封面氛围模糊移出 UI 主线程并加入滑块防抖；`SwipeTrackRow` 与选歌列表全面启用 `ListView` 视图复用。
- **安全与底层加固**：自动生成的房间/传歌暗号升级为 10 位高熵字母数字串（保留手动自定义暗号兼容并提示短纯数字风险）；`gmusic_uac.c` 补齐 URB 提交状态原子性与 seek/flush 帧计数锁同步；`build.sh` 自动读取 `AndroidManifest.xml` 版本号。

完整版本历史见 [CHANGELOG.md](CHANGELOG.md)，静态主题格式说明见 [EXTENSIONS.md](EXTENSIONS.md)。

## 构建与安装

在准备好 JDK、GCC/Clang、`aapt2`、`zipalign`、`apksigner` 以及 `tools/` 下的 `android.jar`、`android-res.jar`、`r8.jar` 后，直接执行：

```sh
sh build.sh
```

构建产物位于 `build/G-music-0.45.apk`（版本号自动读取自 `AndroidManifest.xml`）。在 Termux 中可直接复制到下载目录覆盖安装：

```sh
cp build/G-music-0.45.apk ~/storage/downloads/
```

> 签名私钥与密码绝不提交到仓库。脚本会校验 `signing-certificate.sha256`，优先读取本机 `tools/pulse.keystore` 或 `$HOME/.local/share/gmusic-signing/pulse.keystore`，防止误用新密钥导致无法覆盖更新。

## 回归验证

```sh
sh tests/check-045.sh
```

自动化脚本覆盖完整编译、DEX 打包、静态包合规检查（`tests/static-package-check.py`）以及 `DeviceSongIdentityCheck`、`DeviceLibraryCheck`、`DevicePlaybackRecoveryCheck`、`DeviceDataCheck`、`DeviceFavoritesCheck`、`DeviceQueueReorderCheck`、`DeviceVisualSettingsCheck`、`UsbExclusiveCheck` 等设备端单元测试。真机触屏手感、通知栏交互与外接 USB 解码器仍需安装 APK 后实测确认。

## 许可证

本项目采用 [MIT License](LICENSE) 开源。
