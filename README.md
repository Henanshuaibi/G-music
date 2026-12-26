# G music

极简、零第三方依赖的 Android 音乐播放器（Java 8 + 原生 C/JNI），主打 **母带级 64-bit 音频管线、自研 UAC 1.0/2.0 硬件独占直驱、十二大师一键调音矩阵、影院级横屏 CD 声波可视化、桌面悬浮歌词、免 VPN 双源歌词与油管/B站无感双源听歌**。

- **包名**：`cn.pulse.player`（当前版本 `1.39` / `versionCode 139`）
- **系统支持**：Android 8.0 – Android 15（`minSdk 26` / `targetSdk 35`，含 16KB 页对齐原生库）
- **依赖体积**：0 第三方运行时库，纯 Android Framework + 自研 `libgmusic_uac.so`

## 核心特性

| 模块 | 亮点说明 |
| --- | --- |
| **Hi-Fi 音频与 UAC 硬件直驱** | 自研 [`libgmusic_uac.so`](jni/gmusic_uac.c) 绕过 Android `AudioFlinger` 与 48kHz 重采样，完整支持 UAC 1.0/2.0 异步显式时钟反馈、跨包 5ms 防爆音包络与安全退出 URB 排空；支持 2x/4x 整数倍升频（32-Tap 线性/最小相位 Kaiser-Sinc LUT）、64-bit 24-bit 纯净 TPDF 与 16-bit 5 阶噪声整形。 |
| **64-bit 母带调音台** | [`HiFiDsp.java`](src/cn/pulse/player/HiFiDsp.java) + [`MasteringEngine.java`](src/cn/pulse/player/MasteringEngine.java) + [`Convolver.java`](src/cn/pulse/player/Convolver.java) 内置十二大师声学矩阵、晶透亮丽版「旗舰揭纱解析」、IE 200 / TRN 美人鱼 / 蓝牙独立耳机档位、10 段 64-bit AutoEQ/PEQ、2×2 分区 FFT 卷积、2x 抗混叠有损 DSEE（9.8–20kHz）与甲类胆味、3ms 4x 真峰值前瞻限幅及可选 ITU-R BS.1770-4 响度统一。 |
| **音频可视化与封面系统** | 竖屏暗黑毛玻璃控制栏、超细可拖动 [`SlimProgressBar`](src/cn/pulse/player/SlimProgressBar.java)、后台异步氛围模糊与动态取色；前台声波节奏由 `HiResPlayer` 零双解码直采驱动；双击进入横屏影院模式。 |
| **外部歌单与双源听歌** | 一键导入网易云 / QQ 音乐 / 酷我 / B站收藏夹或文本歌单，支持 B站 WBI 签名 `/x/player/wbi/playurl` 高码率拉流、0ms 真无缝切歌、整曲 RAM 预载、可控 LRU 离线磁盘缓存、B站 SESSDATA 音质解锁及油管/B站自动跨源回退。 |
| **系统生态与后台保活** | [`VivoAtomicBridge.java`](src/cn/pulse/player/VivoAtomicBridge.java) + `MediaBrowserService` 原生接入 vivo OriginOS 原子随身听 / 原子岛（封面、进度条、红心、整段 LRC 歌词与三大歌单点播）、网易云双语 + LRCLIB 并行词库、桌面悬浮歌词及五重后台保活。 |
| **多端加密云同步** | 端到端 AES-256-GCM 加密的 LWW-CRDT 双向同步（支持喜欢、歌单与歌单单曲增删同步，可选 WebDAV，本地凭据强制 Keystore 加密）与 10 位高熵随机传歌暗号。 |

## 1.39 最新更新

- **vivo 原子随身听 / 原子岛原生满血适配**：`PlayerService` 升级为标准 `MediaBrowserService` 并声明 `com.vivo.musicwidgetmix.support.service`、`MediaBrowserService`、`MEDIA_BUTTON` 与 `appCategory="audio"`，完整写入 `vivomusicmix` `4095` 能力位、`lrc_change` 整段同步歌词、`RATING_HEART` 红心双向同步、循环/随机模式切换以及「当前播放 / 我喜欢的音乐 / 本地音乐」三大歌单直连点播。
- **继承 1.38 / 1.37 / 1.36 全部核心升级**：晶透亮丽版「旗舰揭纱解析」与 `>850 Hz` 纯高频瞬态增强、B 站 WBI 签名高码率拉流、R128 默认关闭释放满幅动态、蓝牙零 Haas 梳状滤波、UAC 小尾巴音量防风暴/跨包淡入淡出/退出排空 URB、零双份解码 `LiveFeed` 及息屏省电。

完整历史变更见 [CHANGELOG.md](CHANGELOG.md)，静态主题格式说明见 [EXTENSIONS.md](EXTENSIONS.md)。

## 构建与安装

在准备好 JDK、GCC/Clang、`aapt2`、`zipalign`、`apksigner` 以及 `tools/` 下的 `android.jar`、`android-res.jar`、`r8.jar` 后，执行：

```sh
sh build.sh
```

构建产物位于 `build/G-music-1.39.apk`（版本号自动读取自 `AndroidManifest.xml`）。推送 `v*` 标签后 GitHub Actions 会自动编译 `arm64-v8a` 原生库、签名并发布到 GitHub Releases。

> 签名私钥与密码绝不提交到仓库，构建脚本会严格校验 `signing-certificate.sha256`。

## 回归验证

```sh
sh tests/check.sh
```

自动化脚本覆盖编译、DEX 打包、静态包合规检查（`tests/static-package-check.py`）与各核心模块测试。真机触屏手感、系统级电源行为与物理 USB DAC 仍需安装 APK 后在目标设备实测确认。

## 许可证

本项目采用 [MIT License](LICENSE) 开源。
