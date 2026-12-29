# G music

极简、零第三方依赖的 Android Hi-Fi 音乐播放器（Java 8 + 纯 C / ARM64 NEON 原生音频引擎），仅 **~620 KB** 安装包体积，却集成了 **按歌自动智选调音（抗前奏静音误判）、八大零重叠 4×2 高对比声学矩阵、单层零弹窗调音面板、循证耳机睡眠模式（0.1Hz 呼吸海浪 + 防惊醒柔音 + 翻身音量锁）、神经科学学习专注模式（人声退隐 + 16Hz 神经锁相 + 宿舍语声掩蔽）、全周期听歌时长统计、手机端 HQPlayer（1024 阶升频 + 实时 PCM→DSD256）、UAC2 原生 Raw DSD 与 AAudio MMAP 双硬件独占、4 秒真脉冲卷积 + 4096 阶线性相位、0 MB 实时四轨物理分轨、AES69 `.sofa` + 60 Hz 360° 空间头追、护耳听力保护、WebDAV / NAS 无损曲库与 vivo 原子随身听原生接入**。

- **当前版本**：`v2.15`（`versionCode 215`，包名 `cn.pulse.player`）
- **系统支持**：Android 8.0 – Android 15（`minSdk 26` / `targetSdk 35`，16 KB 页对齐 `arm64-v8a` 原生库）
- **依赖体积**：0 第三方运行时依赖，纯 Android Framework + 自研 [`libgmusic_uac.so`](jni/gmusic_uac.c)
- **直接下载**：前往 [Releases](https://github.com/Henanshuaibi/G-music/releases/latest) 获取最新已签名 `G-music-2.15.apk`

## v2.15 亮点与次世代原生声学引擎

| 引擎 | 核心实现与能力 |
| --- | --- |
| **按歌自动智选调音 + 八大零重叠听感** | [`SmartAutoTuner.java`](src/cn/pulse/player/SmartAutoTuner.java) + [`HiFiDsp.java`](src/cn/pulse/player/HiFiDsp.java) + [`SoundConsoleUi.java`](src/cn/pulse/player/SoundConsoleUi.java)：0ms 词界/歌手识别 + 50ms 实时声学指纹，内置 `-38.4 dBFS` 静音门限跳过前奏空白与非对称 6s/18s 双阶段判定（不把流行前奏误判成纯音乐）；16 种重复调音精炼为 **旗舰揭纱 / 醇厚胆机 / 维也纳厅 / 全景声场 / 清甜人声 / 电音炮王 / ACG燃曲 / 黑胶夜听** 八大零重叠高对比模式，并重做为单层暗黑毛玻璃面板、零嵌套弹窗零 Toast 打扰。 |
| **手机端 HQPlayer（C + NEON）** | [`gmusic_hq.h`](jni/gmusic_hq.h) + [`HqUpsamplerEngine.java`](src/cn/pulse/player/HqUpsamplerEngine.java)：1024 阶 Apodizing Kaiser-Bessel Poly-Sinc 整数倍升频（最高 384 kHz，实测 0–20 kHz SNR 150.7 dB）；5 阶/7 阶 CIFF 实时 PCM→DSD64 / DSD128 / DSD256 Σ-Δ 调制（1-bit SNR 116.0 / 151.7 dB），自动匹配 **UAC2 原生 Raw `DSD_U32_BE`** 或优雅降级 **DoP v1.1**，并在调制前完成 32-bit 浮点无损控音。 |
| **4 秒真脉冲卷积 + 4096 阶线性相位** | [`gmusic_conv.h`](jni/gmusic_conv.h) + [`Convolver.java`](src/cn/pulse/player/Convolver.java)：纯 C + NEON 2×2 真立体声 UPOLS 分区 FFT 卷积扩至 **192 分区（196,608 阶 / 4.096 秒 @ 48 kHz）**，外部 `.irs` / `.wav` 脉冲支持达 **24 MB**；新增 **4096 阶严格 Type-I 对称零相移线性相位 FIR** 与 3071 样本精确干湿同相叠加。 |
| **AAudio MMAP 独占 + 蓝牙真实编码** | [`gmusic_aaudio.h`](jni/gmusic_aaudio.h) + [`AAudioOutput.java`](src/cn/pulse/player/AAudioOutput.java)：动态加载 `libaaudio.so` 为有线耳机/手机内置 DAC 开启低抖动 MMAP 独占直通（含 5ms 防爆音包络、暂停休眠与静默切路由）；[`BluetoothInspector.java`](src/cn/pulse/player/BluetoothInspector.java) 实时读取当前 A2DP 编码与码率（LDAC 990k/660k/330k/ABR、LHDC、aptX HD/Adaptive、AAC、SBC），带宽降级时自动联动防闷高频补偿。 |
| **0 MB 实时四轨物理分轨调音台** | [`gmusic_hpss.h`](jni/gmusic_hpss.h) + [`StemMixerEngine.java`](src/cn/pulse/player/StemMixerEngine.java)：纯 C + ARM64 NEON 1024 点 75% 重叠 STFT 中值滤波 HPSS + 居中频谱分离（COLA 128.1 dB），零 AI 模型体积，实时独立调节 **居中人声 / 和声弦乐 / 鼓点瞬态 / 伴奏外扩**，页内单行胶囊直切纯伴奏、突人声、柔鼓点。 |
| **真 `.sofa` 个人头模 + 60 Hz 头追** | [`SofaHrtf.java`](src/cn/pulse/player/SofaHrtf.java) + [`HeadTracker.java`](src/cn/pulse/player/HeadTracker.java) + [`HrtfEngine.java`](src/cn/pulse/player/HrtfEngine.java)：零依赖纯 Java 解析标准 AES69 HDF5（Superblock v0/v2，连续与 deflate 分块）`.sofa` 及 JSON/WAV HRIR，ITD 对齐 360° 插值；支持 Android 13+ 空间耳机动态 IMU 热插拔自动接管与手机 60 Hz 陀螺仪动态转头声场锚定。 |

## 完整核心特性

| 模块 | 亮点说明 |
| --- | --- |
| **双硬件独占与纯 C 无损硬解** | [`gmusic_uac.c`](jni/gmusic_uac.c) + [`gmusic_dec.h`](jni/gmusic_dec.h) + [`UsbDacDriver.java`](src/cn/pulse/player/UsbDacDriver.java) + [`NativeLosslessDecoder.java`](src/cn/pulse/player/NativeLosslessDecoder.java)：完整 UAC 1.0/2.0 USB 硬件直驱（异步显式时钟反馈、硬件音量直控防风暴、跨包 5ms 余弦防爆音、安全退出 URB 排空）；原生 C RFC 9639 24-bit FLAC、16/24/32-bit WAV、DSD64/128/256（Raw DSD / DoP v1.1 直通及 128 阶 + BW4 硬解）；96-Tap Kaiser-Sinc 重采样、64-bit 24-bit 纯净 TPDF 与 5 阶噪声整形。 |
| **64-bit 参考级声学与调音台** | [`HiFiDsp.java`](src/cn/pulse/player/HiFiDsp.java) + [`MasteringEngine.java`](src/cn/pulse/player/MasteringEngine.java) + [`HallFdnEngine.java`](src/cn/pulse/player/HallFdnEngine.java) + [`DynamicRestorer.java`](src/cn/pulse/player/DynamicRestorer.java)：八大零重叠 4×2 声学矩阵、16 路 FDN 维也纳/音乐厅 1.9 秒丝绒余韵、KEMAR 双耳外化（头围 ITD + 耳廓深度可调）、实时反削波与微动态重建、4x 真峰值前瞻砖墙限幅、无损自动旁路 DSEE 2.0、10 段 64-bit AutoEQ/PEQ、IE 200 / TRN 美人鱼 / 蓝牙独立耳机档位与主屏长按秒切 100% 逐位一致 A/B 原声对比。 |
| **循证睡眠 / 学习模式与多端时长统计** | [`SleepMode.java`](src/cn/pulse/player/SleepMode.java) + [`SleepAmbientEngine.java`](src/cn/pulse/player/SleepAmbientEngine.java) + [`StudyMode.java`](src/cn/pulse/player/StudyMode.java) + [`ListeningStats.java`](src/cn/pulse/player/ListeningStats.java)：循证耳机睡眠模式（5–120 分钟有限定时 + 2 分钟 `r^2.2` 淡出 + `-3.0 dBTP` 防惊醒柔音 + 息屏/USB 双端翻身音量锁 + 0 MB 离线采样率无关 0.1Hz 呼吸海浪/轻雨/柔粉红噪 + 醒来安全还原）；神经科学学习专注模式（稳态护耳 + 3 档 HPSS 人声退隐 + 可选 16Hz 神经锁相 + 宿舍语声掩蔽 SSN）；独立分设备 G-Counter 听歌时长账本（今日/本周/本月/年度/总时长 + 近 7 日柱状图 + 常听 Top 5，手机与平板同账号云同步自动精准相加不重复）。 |
| **护耳听力保护与 60 秒耳道校准** | [`EarCalibrationUi.java`](src/cn/pulse/player/EarCalibrationUi.java) + [`SoundConsoleUi.java`](src/cn/pulse/player/SoundConsoleUi.java)：内置 60 秒交互式扫频耳道共振峰/听阈个人校准；一键「护耳模式」联动 3.4k/7.2k 防疲劳滤峰、-2.5 dBTP 突响稳压、USB 独占安全音量上限、ISO 226 深夜等响补偿与 WHO 60/60 连续久听提醒。 |
| **视觉、歌词与系统生态** | 竖屏暗黑毛玻璃控制栏 + 横屏影院旋转 CD 声波专注模式（均支持左右滑动切歌）、零双解码 `LiveFeed` 声波节奏、桌面悬浮歌词、网易云双语 + LRCLIB 并行词库；[`VivoAtomicBridge.java`](src/cn/pulse/player/VivoAtomicBridge.java) 原生接入 vivo OriginOS 原子随身听 / 原子岛（封面、进度条、红心、LRC 歌词与三大歌单点播）及五重后台防杀保活。 |
| **多源曲库、NAS 与加密云同步** | [`WebDavClient.java`](src/cn/pulse/player/WebDavClient.java) 直连 Alist / 群晖 / Nextcloud WebDAV 无损曲库；一键导入网易云 / QQ 音乐 / 酷我 / B站收藏夹及文本歌单；B站 WBI 签名高码率拉流 + Keystore 加密 `SESSDATA` 无损解锁 + 油管/B站自动回退；0.000ms 真无缝切歌、整曲 RAM 预载、可控 LRU 离线缓存；端到端 AES-256-GCM 加密 LWW-CRDT 多端云同步与 10 位高熵传歌暗号。 |

## 原生模块一览（`jni/`）

- [`jni/gmusic_uac.c`](jni/gmusic_uac.c)：UAC 1.0/2.0 等时传输核心、异步时钟反馈、5ms 跨包包络与 URB 生命周期管理
- [`jni/gmusic_dec.h`](jni/gmusic_dec.h)：纯 C RFC 9639 16/24-bit FLAC 解码器与 128 阶 + BW4 DSD64/128/256 抽取器
- [`jni/gmusic_hq.h`](jni/gmusic_hq.h)：C + ARM64 NEON 1024 阶 Apodizing Poly-Sinc 升频器 + 5/7 阶 CIFF DSD64/128/256 Σ-Δ 调制器
- [`jni/gmusic_conv.h`](jni/gmusic_conv.h)：C + ARM64 NEON 4 秒 192 分区 2×2 真立体声 UPOLS 卷积引擎
- [`jni/gmusic_hpss.h`](jni/gmusic_hpss.h)：C + ARM64 NEON 1024 点 STFT 中值滤波 HPSS + 居中人声/伴奏四轨物理分轨引擎
- [`jni/gmusic_aaudio.h`](jni/gmusic_aaudio.h)：动态 `dlopen("libaaudio.so")` AAudio MMAP 硬件低抖动独占无锁环缓输出

完整版本演进见 [CHANGELOG.md](CHANGELOG.md)，静态主题格式说明见 [EXTENSIONS.md](EXTENSIONS.md)。

## 构建与安装

在准备好 JDK、Android SDK（`aapt2`、`d8`、`zipalign`、`apksigner`）与 Android NDK（或本机 GCC/Clang）后，执行：

```sh
sh build.sh
```

构建产物位于 `build/G-music-2.15.apk`（版本号自动读取自 `AndroidManifest.xml`）。推送 `v*` 标签后 GitHub Actions 会自动使用 NDK 编译 `arm64-v8a` NEON 原生库、签名验签并发布到 GitHub Releases。

> 签名私钥与密码绝不提交到仓库，构建流程会严格校验 [`signing-certificate.sha256`](signing-certificate.sha256)。

## 回归验证

```sh
sh tests/check.sh
```

自动化校验覆盖全量编译、DEX 打包、静态包合规审计（[`tests/static-package-check.py`](tests/static-package-check.py)）以及 [`tests/UsbExclusiveCheck.java`](tests/UsbExclusiveCheck.java) 中的全链路音频与协议单测。物理 USB 小尾巴、蓝牙编码握手与系统电源策略仍建议在真机安装 APK 后实测确认。

## 许可证

本项目采用 [MIT License](LICENSE) 开源。
