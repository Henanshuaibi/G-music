# G music

极简、零第三方依赖的 Android 音乐播放器（Java 8 + 原生 C/JNI），主打 **母带级 64-bit 音频管线、自研 UAC 1.0/2.0 硬件独占直驱、十二大师一键调音矩阵、影院级横屏 CD 声波可视化、桌面悬浮歌词、免 VPN 双源歌词与油管/B站无感双源听歌**。

- **包名**：`cn.pulse.player`（当前版本 `1.36` / `versionCode 136`）
- **系统支持**：Android 8.0 – Android 15（`minSdk 26` / `targetSdk 35`，含 16KB 页对齐原生库）
- **依赖体积**：0 第三方运行时库，纯 Android Framework + 自研 `libgmusic_uac.so`

## 核心特性

| 模块 | 亮点说明 |
| --- | --- |
| **Hi-Fi 音频与 UAC 硬件直驱** | 自研 [`libgmusic_uac.so`](jni/gmusic_uac.c) 绕过 Android `AudioFlinger` 与 48kHz 重采样，完整支持 UAC 1.0/2.0 异步显式时钟反馈、跨包 5ms 防爆音包络与安全退出 URB 排空；支持 2x/4x 整数倍升频（32-Tap 线性/最小相位 Kaiser-Sinc LUT）与 5 阶噪声整形 TPDF 抖动。 |
| **64-bit 母带调音台** | [`HiFiDsp.java`](src/cn/pulse/player/HiFiDsp.java) + [`MasteringEngine.java`](src/cn/pulse/player/MasteringEngine.java) + [`Convolver.java`](src/cn/pulse/player/Convolver.java) 内置十二大师声学矩阵、IE 200 / TRN 美人鱼 / 蓝牙独立耳机档位、10 段 64-bit AutoEQ/PEQ、2×2 分区 FFT 卷积、2x 抗混叠 DSEE 与甲类胆味、3ms 4x 真峰值前瞻限幅及 ITU-R BS.1770-4 跨曲响度统一。 |
| **音频可视化与封面系统** | 竖屏暗黑毛玻璃控制栏、超细可拖动 [`SlimProgressBar`](src/cn/pulse/player/SlimProgressBar.java)、后台异步氛围模糊与动态取色；前台声波节奏由 `HiResPlayer` 零双解码直采驱动；双击进入横屏影院模式。 |
| **外部歌单与双源听歌** | 一键导入网易云 / QQ 音乐 / 酷我 / B站收藏夹或文本歌单，支持 0ms 真无缝切歌、整曲 RAM 预载、可控 LRU 离线磁盘缓存、B站 SESSDATA 24bit/96kHz FLAC 解锁及油管/B站自动跨源回退。 |
| **歌词与后台保活** | 网易云公开词库（免 VPN 双语）+ LRCLIB 并行竞速、独立文件 LRU 歌词缓存、桌面悬浮歌词（息屏自动停刷省电）；内置五重后台保活、拔出 USB 小尾巴即时静音保护与暂停原因诊断。 |
| **多端加密云同步** | 端到端 AES-256-GCM 加密的 LWW-CRDT 双向同步（支持喜欢、歌单与歌单单曲增删同步，可选 WebDAV，本地凭据强制 Keystore 加密）与 10 位高熵随机传歌暗号。 |

## 1.36 最新更新

- **「旗舰揭纱解析」深度去闷去杂**：重排 DSP 阶段顺序（先线性 FIR 再动态/有损空气/瞬态），收紧多段向上压缩不再拔高背景伴奏与混响；关闭「旗舰揭纱解析」的全通相位涂抹与无损 DSEE 合成毛刺，修复通用档误用温润砍高频 EQ；重调 IE 200 / TRN 美人鱼 1024 阶旗舰 FIR、人声频点（2.25–2.55 kHz）与增益余量，告别鼻音发闷与限幅器抽吸，升级后自动刷新旧版内置大师档位。
- **UAC 小尾巴音量稳定性与驱动加固**：修复连按/长按音量键时向 USB EP0 狂发不支持的静音控制请求（STALL 风暴）与双倍通知栏刷新问题；新增 40ms 合并节流、连续 EP0 失败自动熔断回退软件音量、前台实体音量键直接接管 USB 独占音量（配轻量浮层反馈）；C 驱动升级跨包 5ms 余弦淡入淡出与退出前 URB 安全排空，杜绝爆音与退出悬空 URB。
- **隐私安全与零双份流量**：新增不含 Cookie 的 `BiliClient.mediaHeaders()`，彻底阻断 B 站 `SESSDATA` 发往第三方 CDN 或系统下载器；`usbReceiver` 收紧为 `RECEIVER_NOT_EXPORTED`；本地凭据强制走 Android Keystore 加密；`HiResPlayer` 直连 `PcmAnalyzer.LiveFeed` 供给前景频谱，并消除播前重复 HTTPS 探测，省去一半流量与双解码 CPU。
- **母带 DSP 与高采样率修复**：修复 `MasteringEngine` 3ms 前瞻限幅器 `int` 计数器溢出并将 2x Half-Band 滤波器改为零搬移环形缓冲；修复 `HiFiDsp` 单声道音轨未同步右声道问题；统一 `LoudnessEngine` 限幅器模式判断并将 R128 写盘迁至后台单线程；192kHz 曲尾排空动态对齐实际 DSP 总延迟。
- **息屏省电、拔出保护与缓存同步**：`FloatingLyrics` 息屏自动停刷、整曲进内存后自动释放 `WifiLock`；拔出 USB 小尾巴时立即暂停保护不再误转外放；更新 B 站 `SESSDATA` 自动清旧音质缓存；歌词缓存迁出 `SharedPreferences` 改为独立文件 LRU；云同步补齐歌单单曲级 LWW 删除同步；拆分 `CloudSyncUi` 与 `SoundConsoleUi` 精简 `MainActivity`。

完整历史变更见 [CHANGELOG.md](CHANGELOG.md)，静态主题格式说明见 [EXTENSIONS.md](EXTENSIONS.md)。

## 构建与安装

在准备好 JDK、GCC/Clang、`aapt2`、`zipalign`、`apksigner` 以及 `tools/` 下的 `android.jar`、`android-res.jar`、`r8.jar` 后，执行：

```sh
sh build.sh
```

构建产物位于 `build/G-music-1.36.apk`（版本号自动读取自 `AndroidManifest.xml`）。推送 `v*` 标签后 GitHub Actions 会自动编译 `arm64-v8a` 原生库、签名并发布到 GitHub Releases。

> 签名私钥与密码绝不提交到仓库，构建脚本会严格校验 `signing-certificate.sha256`。

## 回归验证

```sh
sh tests/check.sh
```

自动化脚本覆盖编译、DEX 打包、静态包合规检查（`tests/static-package-check.py`）与各核心模块测试。真机触屏手感、系统级电源行为与物理 USB DAC 仍需安装 APK 后在目标设备实测确认。

## 许可证

本项目采用 [MIT License](LICENSE) 开源。
