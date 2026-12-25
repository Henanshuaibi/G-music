# G music

极简、零第三方依赖的 Android 音乐播放器（Java 8 + 原生 C/JNI），主打 **母带级 64-bit 音频管线、自研 UAC 1.0/2.0 硬件独占直驱、十二大师一键调音矩阵、影院级横屏 CD 声波可视化、桌面悬浮歌词、免 VPN 双源歌词与油管/B站无感双源听歌**。

- **包名**：`cn.pulse.player`（当前版本 `1.37` / `versionCode 137`）
- **系统支持**：Android 8.0 – Android 15（`minSdk 26` / `targetSdk 35`，含 16KB 页对齐原生库）
- **依赖体积**：0 第三方运行时库，纯 Android Framework + 自研 `libgmusic_uac.so`

## 核心特性

| 模块 | 亮点说明 |
| --- | --- |
| **Hi-Fi 音频与 UAC 硬件直驱** | 自研 [`libgmusic_uac.so`](jni/gmusic_uac.c) 绕过 Android `AudioFlinger` 与 48kHz 重采样，完整支持 UAC 1.0/2.0 异步显式时钟反馈、跨包 5ms 防爆音包络与安全退出 URB 排空；支持 2x/4x 整数倍升频（32-Tap 线性/最小相位 Kaiser-Sinc LUT）、64-bit 24-bit 纯净 TPDF 与 16-bit 5 阶噪声整形。 |
| **64-bit 母带调音台** | [`HiFiDsp.java`](src/cn/pulse/player/HiFiDsp.java) + [`MasteringEngine.java`](src/cn/pulse/player/MasteringEngine.java) + [`Convolver.java`](src/cn/pulse/player/Convolver.java) 内置十二大师声学矩阵、纯线性无染「旗舰揭纱解析」、IE 200 / TRN 美人鱼 / 蓝牙独立耳机档位、10 段 64-bit AutoEQ/PEQ、2×2 分区 FFT 卷积、2x 抗混叠有损 DSEE 与甲类胆味、3ms 4x 真峰值前瞻限幅及可选 ITU-R BS.1770-4 响度统一。 |
| **音频可视化与封面系统** | 竖屏暗黑毛玻璃控制栏、超细可拖动 [`SlimProgressBar`](src/cn/pulse/player/SlimProgressBar.java)、后台异步氛围模糊与动态取色；前台声波节奏由 `HiResPlayer` 零双解码直采驱动；双击进入横屏影院模式。 |
| **外部歌单与双源听歌** | 一键导入网易云 / QQ 音乐 / 酷我 / B站收藏夹或文本歌单，支持 B站 WBI 签名 `/x/player/wbi/playurl` 高码率拉流、0ms 真无缝切歌、整曲 RAM 预载、可控 LRU 离线磁盘缓存、B站 SESSDATA 音质解锁及油管/B站自动跨源回退。 |
| **歌词与后台保活** | 网易云公开词库（免 VPN 双语）+ LRCLIB 并行竞速、独立文件 LRU 歌词缓存、桌面悬浮歌词（息屏自动停刷省电）；内置五重后台保活、拔出 USB 小尾巴即时静音保护与暂停原因诊断。 |
| **多端加密云同步** | 端到端 AES-256-GCM 加密的 LWW-CRDT 双向同步（支持喜欢、歌单与歌单单曲增删同步，可选 WebDAV，本地凭据强制 Keystore 加密）与 10 位高熵随机传歌暗号。 |

## 1.37 最新更新

- **B 站 WBI 签名高码率拉流**：升级 `/x/player/wbi/playurl` 官方签名接口（兼容游客与普通免费账号，自动回退旧接口），解除老接口低码率限制，稳定拿取免费最高 `30280` 高码率 AAC；大会员账号自动优先检索 FLAC/杜比。
- **纯线性零染「旗舰揭纱解析」与底层音质净化**：R128 跨曲等响默认关闭以释放原曲满幅动态与气势；移除蓝牙隐式 `0.4ms Haas` 梳状滤波；「旗舰揭纱解析」升级为零多段压缩、零瞬态泵浦的单路 1024 阶纯线性参考 FIR（重调 IE 200 / TRN 美人鱼饱满自然曲线 + 仅对有损流生效的 2x DSEE 空气重建）；24-bit 打包升级 64-bit `double` 纯净 TPDF 抖动，5 阶噪形限定 `<=48kHz` 16-bit。
- **继承 1.36 全部稳定性与续航升级**：UAC 硬件音量防 EP0 STALL 风暴/跨包 5ms 淡入淡出/退出排空 URB、前台实体音量键接管与浮层、无 Cookie `mediaHeaders()`、零双份下载解码 `LiveFeed`、息屏停刷悬浮词、文件 LRU 歌词缓存与歌单曲目级 CRDT 同步。

完整历史变更见 [CHANGELOG.md](CHANGELOG.md)，静态主题格式说明见 [EXTENSIONS.md](EXTENSIONS.md)。

## 构建与安装

在准备好 JDK、GCC/Clang、`aapt2`、`zipalign`、`apksigner` 以及 `tools/` 下的 `android.jar`、`android-res.jar`、`r8.jar` 后，执行：

```sh
sh build.sh
```

构建产物位于 `build/G-music-1.37.apk`（版本号自动读取自 `AndroidManifest.xml`）。推送 `v*` 标签后 GitHub Actions 会自动编译 `arm64-v8a` 原生库、签名并发布到 GitHub Releases。

> 签名私钥与密码绝不提交到仓库，构建脚本会严格校验 `signing-certificate.sha256`。

## 回归验证

```sh
sh tests/check.sh
```

自动化脚本覆盖编译、DEX 打包、静态包合规检查（`tests/static-package-check.py`）与各核心模块测试。真机触屏手感、系统级电源行为与物理 USB DAC 仍需安装 APK 后在目标设备实测确认。

## 许可证

本项目采用 [MIT License](LICENSE) 开源。
