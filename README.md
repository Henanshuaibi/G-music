# G music

极简、零第三方依赖的 Android Hi-Fi 音乐播放器（Java 8 + 纯 C / ARM64 NEON 原生音频引擎），仅 **~640 KB** 安装包体积，却集成了 **顶刊八核 4×2 音质矩阵（含轻柔/标准/极致 3 档力度）、顶刊护耳 2.0（WHO-ITU H.870 实时 A 计权周声剂量 + 1.2 ms 尖峰防卫 + 全通道音量上限 + 1.2 s 防炸耳软起声 + 锁屏 5 分钟透气闭环）、YouTube 5 客户端免 403 长连接稳流、按歌自动智选调音、八大零重叠听感、循证耳机睡眠模式、神经科学学习专注模式、多端精准相加听歌时长统计、手机端 HQPlayer（1024 阶升频 + 实时 PCM→DSD256）、UAC2 原生 Raw DSD 与 AAudio MMAP 双硬件独占、4 秒真脉冲卷积 + 4096 阶线性相位、0 MB 实时四轨物理分轨、AES69 `.sofa` + 60 Hz 360° 空间头追、WebDAV / NAS 无损曲库与 vivo 原子随身听原生接入**。

- **当前版本**：`v2.40`（`versionCode 240`，包名 `cn.pulse.player`）
- **系统支持**：Android 8.0 – Android 15（`minSdk 26` / `targetSdk 35`，16 KB 页对齐 `arm64-v8a` 原生库）
- **依赖体积**：0 第三方运行时依赖，纯 Android Framework + 自研 [`libgmusic_uac.so`](jni/gmusic_uac.c)
- **直接下载**：前往 [Releases](https://github.com/Henanshuaibi/G-music/releases/latest) 获取最新已签名 `G-music-2.40.apk`

## v2.40 旗舰核心：顶刊八核 + 护耳 2.0 + 油管长连接免断流

| 引擎 | 核心实现与能力 |
| --- | --- |
| **顶刊八核 4×2 音质矩阵 + 3 档力度** | [`SoundConsoleUi.java`](src/cn/pulse/player/SoundConsoleUi.java) + [`gmusic_hpss.h`](jni/gmusic_hpss.h) + [`HrtfEngine.java`](src/cn/pulse/player/HrtfEngine.java) + [`DynamicRestorer.java`](src/cn/pulse/player/DynamicRestorer.java) + [`MasteringEngine.java`](src/cn/pulse/player/MasteringEngine.java)：调音台提供对称 4×2 八核直开开关 + 一键 **轻柔 0.65× / 标准 1.00× / 极致 1.45×** 全局力度：**耳蜗掀窗帘**（24 段 Bark 掩蔽解闷 + 打击乐 LTAS）、**丝滑去毛刺**（513 频点 ERB 自适应步长 Soothe2 级动态融峰）、**高频开天窗**（锁相 2× 谐波 + 瞬态 10–20 kHz 延展）、**压烂歌解放**（Janssen AR 反削波 + 三段动态重建）、**3D 脱塞舞台**（2026 正前方 0° 外化 + DirAC + Blauert `7.6k` 顶棚高度与 2026 *JASA* `1kHz` 前后锚定）、**贴耳去混响**（Habets/Lemercier 频率相关衰减 STFT 盲去混响）、**箱体真下潜**（`<135 Hz` 相位对齐 + 锁相 `33–66 Hz` 超低潜合成）与 **模拟磁带味**（2× 过采样 Jiles-Atherton 磁滞建模），底部配安静白话内联说明条；IE 200 / TRN 美人鱼基底采用 **2025 B&K 5128 扩散场靶曲线**，纯原声与 A/B 对比 100% 逐位旁路。 |
| **顶刊护耳 2.0 + 频段隔音盾 + 40 Hz 专注** | [`EarDoseMeter.java`](src/cn/pulse/player/EarDoseMeter.java) + [`SleepAmbientEngine.java`](src/cn/pulse/player/SleepAmbientEngine.java) + [`HiFiDsp.java`](src/cn/pulse/player/HiFiDsp.java) + [`HiResPlayer.java`](src/cn/pulse/player/HiResPlayer.java) + [`SleepMode.java`](src/cn/pulse/player/SleepMode.java) + [`StudyMode.java`](src/cn/pulse/player/StudyMode.java)：护耳 2.0 联动 ERB 513 频点动态去毛刺、`1.2 ms` 声学峰度尖峰防卫、**USB + 蓝牙 + 有线全通道音量上限**、`1.2 s` 余弦软起声、**WHO-ITU H.870 近 7 日 A 计权声剂量计**、30 分钟渐进耳蜗减压与 **锁屏静默 5 分钟透气倒计时**；睡眠/学习模式新增 0 MB **心理声学频段隔音盾**（`<850 Hz` 暖棕噪低频隔噪盾、LP-SSN 语声隔音盾、自然溪流隔音盾 + 音乐空隙自适应底噪互补）；学习模式新增 **40 Hz Gamma 乐音（仅调 `180 Hz–4.2 kHz` 谐波不伤低高频）**、空间静谧收敛（防声像抢夺视觉注意）与纯隔音盾 16 Hz / 40 Hz 律动。 |
| **YouTube 5 客户端免 403 稳流** | [`YtClient.java`](src/cn/pulse/player/YtClient.java) + [`HttpAudioSource.java`](src/cn/pulse/player/HttpAudioSource.java)：主用 `VISIONOS 1.02/1.03/1.01` 级联带 `params:"2AMB"` 的 `ANDROID / IOS` 协议栈，原生支持 `googlevideo` `&range=` 切片、`itag` 锁定与 HTTP/1.1 Keep-Alive TLS 长连接复用，根治播满 1 分钟触发 403 断流与长纯音乐 VPN 反复重连。 |
| **顶刊 10 项底层声学参考架构** | [`HiFiDsp.java`](src/cn/pulse/player/HiFiDsp.java) + [`EarCalibration.java`](src/cn/pulse/player/EarCalibration.java)：Vicanek (2016) 抗高频畸变模拟匹配滤波器、16 抽头双耳 DVN 对侧早期反射、耳机灵敏度感知 + 实时 LUFS 5 段 ISO 226:2023 等响、分频低互调虚拟低音、AES TD1008 蓝牙/升频真峰值天花板、独立左右耳道 1/3 倍频程窄带粉红噪 HpTF 校准层与 2025 顶刊纯音乐学习声学引擎。 |
| **按歌自动智选调音 + 八大零重叠听感** | [`SmartAutoTuner.java`](src/cn/pulse/player/SmartAutoTuner.java) + [`HiFiDsp.java`](src/cn/pulse/player/HiFiDsp.java) + [`SoundConsoleUi.java`](src/cn/pulse/player/SoundConsoleUi.java)：0ms 词界/歌手识别 + 50ms 实时声学指纹，内置 `-38.4 dBFS` 静音门限跳过前奏空白与非对称 6s/18s 双阶段判定（不把流行前奏误判成纯音乐）；八大零重叠高对比模式（**旗舰揭纱 / 醇厚胆机 / 维也纳厅 / 全景声场 / 清甜人声 / 电音炮王 / ACG燃曲 / 黑胶夜听**），单层暗黑毛玻璃面板、零嵌套弹窗零 Toast 打扰。 |
| **手机端 HQPlayer（C + NEON）** | [`gmusic_hq.h`](jni/gmusic_hq.h) + [`HqUpsamplerEngine.java`](src/cn/pulse/player/HqUpsamplerEngine.java)：1024 阶 Apodizing Kaiser-Bessel Poly-Sinc 整数倍升频（最高 384 kHz，实测 0–20 kHz SNR 150.7 dB）；5 阶/7 阶 CIFF 实时 PCM→DSD64 / DSD128 / DSD256 Σ-Δ 调制（1-bit SNR 116.0 / 151.7 dB），自动匹配 **UAC2 原生 Raw `DSD_U32_BE`** 或优雅降级 **DoP v1.1**，并在调制前自动预留 `-1.5 dBTP` 过采样安全余量。 |
| **4 秒真脉冲卷积 + 4096 阶线性相位** | [`gmusic_conv.h`](jni/gmusic_conv.h) + [`Convolver.java`](src/cn/pulse/player/Convolver.java)：纯 C + NEON 2×2 真立体声 UPOLS 分区 FFT 卷积扩至 **192 分区（196,608 阶 / 4.096 秒 @ 48 kHz）**，外部 `.irs` / `.wav` 脉冲支持达 **24 MB**；新增 **4096 阶严格 Type-I 对称零相移线性相位 FIR** 与 3071 样本精确干湿同相叠加。 |
| **AAudio MMAP 独占 + 蓝牙真实编码** | [`gmusic_aaudio.h`](jni/gmusic_aaudio.h) + [`AAudioOutput.java`](src/cn/pulse/player/AAudioOutput.java)：动态加载 `libaaudio.so` 为有线耳机/手机内置 DAC 开启低抖动 MMAP 独占直通（含 5ms 防爆音包络、暂停休眠与静默切路由）；[`BluetoothInspector.java`](src/cn/pulse/player/BluetoothInspector.java) 实时读取当前 A2DP 编码与码率（LDAC/LHDC/aptX/AAC/SBC），自动联动防闷补偿与 AES TD1008 `-1.5 / -2.0 dBTP` 真峰值天花板。 |
| **0 MB 统一纯 C/NEON STFT 频域引擎** | [`gmusic_hpss.h`](jni/gmusic_hpss.h) + [`StemMixerEngine.java`](src/cn/pulse/player/StemMixerEngine.java)：单次 1024 点 75% 重叠 COLA STFT 零额外延迟集成四轨中值 HPSS、24 段 Bark 掀窗帘、513 频点 Soothe 去毛刺、DirAC 3D+顶棚高度、无 `atan2` 锁相 2× 谐波 BWE、Habets 盲去混响、`<135 Hz` 低频相位对齐与 PAE 环境分离。 |
| **真 `.sofa` 个人头模 + 60 Hz 头追** | [`SofaHrtf.java`](src/cn/pulse/player/SofaHrtf.java) + [`HeadTracker.java`](src/cn/pulse/player/HeadTracker.java) + [`HrtfEngine.java`](src/cn/pulse/player/HrtfEngine.java)：零依赖纯 Java 解析标准 AES69 HDF5（Superblock v0/v2，连续与 deflate 分块）`.sofa` 及 JSON/WAV HRIR，ITD 对齐 360° 插值 + 2026 正前方 0° 外化 + 双耳 DVN 对侧早期反射；支持 Android 13+ 空间耳机动态 IMU 热插拔与手机 60 Hz 陀螺仪头追。 |

## 完整核心特性

| 模块 | 亮点说明 |
| --- | --- |
| **双硬件独占与纯 C 无损硬解** | [`gmusic_uac.c`](jni/gmusic_uac.c) + [`gmusic_dec.h`](jni/gmusic_dec.h) + [`UsbDacDriver.java`](src/cn/pulse/player/UsbDacDriver.java) + [`NativeLosslessDecoder.java`](src/cn/pulse/player/NativeLosslessDecoder.java)：完整 UAC 1.0/2.0 USB 硬件直驱（异步显式时钟反馈、硬件音量直控防风暴、跨包 5ms 余弦防爆音、安全退出 URB 排空）；原生 C RFC 9639 24-bit FLAC、16/24/32-bit WAV、DSD64/128/256（Raw DSD / DoP v1.1 直通及 128 阶 + BW4 硬解）；96-Tap Kaiser-Sinc 重采样、64-bit 24-bit 纯净 TPDF 与 5 阶噪声整形。 |
| **64-bit 参考级声学与调音台** | [`HiFiDsp.java`](src/cn/pulse/player/HiFiDsp.java) + [`MasteringEngine.java`](src/cn/pulse/player/MasteringEngine.java) + [`HallFdnEngine.java`](src/cn/pulse/player/HallFdnEngine.java) + [`DynamicRestorer.java`](src/cn/pulse/player/DynamicRestorer.java)：2025 B&K 5128 靶曲线、顶刊八核矩阵 + 3 档力度、Vicanek 抗畸变全链路滤波、分频低互调虚拟低音、16 路 FDN 维也纳/音乐厅 1.9 秒丝绒余韵、2026 正前方 0° 外化 + DirAC + KEMAR/SOFA、Janssen AR 反削波与三段动态解放、2× 过采样 Jiles-Atherton 真实磁带磁滞、4x 真峰值前瞻限幅、10 段 64-bit AutoEQ PEQ + 独立左右耳道 HpTF 校准层与长按秒切 100% 逐位一致 A/B 原声对比。 |
| **循证睡眠 / 学习模式与多端时长统计** | [`SleepMode.java`](src/cn/pulse/player/SleepMode.java) + [`SleepAmbientEngine.java`](src/cn/pulse/player/SleepAmbientEngine.java) + [`StudyMode.java`](src/cn/pulse/player/StudyMode.java) + [`ListeningStats.java`](src/cn/pulse/player/ListeningStats.java)：循证耳机睡眠模式（5–120 分钟有限定时 + 2 分钟 `r^2.2` 淡出 + `-3.0 dBTP` 防惊醒柔音 + 息屏/USB 双端翻身音量锁 + 0 MB 离线 **低频隔噪盾 `<850 Hz` 暖棕噪**/0.1Hz 呼吸海浪/轻雨/柔粉红噪 + 醒来安全还原）；顶刊神经科学学习专注模式（双向宏观稳态 + `>1.8 kHz` 突变起音柔化 + 空间静谧收敛 + `0.78×` 清晰厅堂 + 3 档 HPSS 人声退隐 + **16 Hz Beta / 40 Hz 频段选择性 Gamma 乐音** + 语声/溪流/低频三大隔音盾与音乐空隙自适应互补）；独立分设备 G-Counter 听歌时长账本（手机与平板同账号云同步自动精准相加不重复）与实时 WHO-ITU H.870 周声剂量估算。 |
| **护耳 2.0 与独立左右耳道校准** | [`EarDoseMeter.java`](src/cn/pulse/player/EarDoseMeter.java) + [`EarCalibration.java`](src/cn/pulse/player/EarCalibration.java) + [`EarCalibrationUi.java`](src/cn/pulse/player/EarCalibrationUi.java) + [`SoundConsoleUi.java`](src/cn/pulse/player/SoundConsoleUi.java)：内置 60 秒 1/3 倍频程窄带粉红噪独立左右耳道 HpTF 共振峰校准（非破坏性叠在 PEQ 之后）；「护耳 2.0」联动 513 频点高清动态去毛刺、`1.2 ms` 尖峰防卫、全通道安全音量上限、`1.2 s` 软起声、30 分钟渐进减压、WHO-ITU H.870 实时剂量与锁屏静默 5 分钟透气倒计时。 |
| **视觉、歌词与系统生态** | 竖屏暗黑毛玻璃控制栏 + 横屏影院旋转 CD 声波专注模式（均支持左右滑动切歌）、零双解码 `LiveFeed` 声波节奏、桌面悬浮歌词、网易云双语 + LRCLIB 并行词库；[`VivoAtomicBridge.java`](src/cn/pulse/player/VivoAtomicBridge.java) 原生接入 vivo OriginOS 原子随身听 / 原子岛（封面、进度条、红心、LRC 歌词与三大歌单点播）及五重后台防杀保活。 |
| **多源曲库、NAS 与加密云同步** | [`WebDavClient.java`](src/cn/pulse/player/WebDavClient.java) 直连 Alist / 群晖 / Nextcloud WebDAV 无损曲库；一键导入网易云 / QQ 音乐 / 酷我 / B站收藏夹及文本歌单；B站 WBI 签名高码率拉流 + Keystore 加密 `SESSDATA` 无损解锁 + 油管 5 客户端免 403 长连接自动回退；0.000ms 真无缝切歌、整曲 RAM 预载、可控 LRU 离线缓存；端到端 AES-256-GCM 加密 LWW-CRDT 多端云同步与 10 位高熵传歌暗号。 |

## 原生模块一览（`jni/`）

- [`jni/gmusic_uac.c`](jni/gmusic_uac.c)：UAC 1.0/2.0 等时传输核心、异步时钟反馈、5ms 跨包包络与 URB 生命周期管理
- [`jni/gmusic_dec.h`](jni/gmusic_dec.h)：纯 C RFC 9639 16/24-bit FLAC 解码器与 128 阶 + BW4 DSD64/128/256 抽取器
- [`jni/gmusic_hq.h`](jni/gmusic_hq.h)：C + ARM64 NEON 1024 阶 Apodizing Poly-Sinc 升频器 + 5/7 阶 CIFF DSD64/128/256 Σ-Δ 调制器
- [`jni/gmusic_conv.h`](jni/gmusic_conv.h)：C + ARM64 NEON 4 秒 192 分区 2×2 真立体声 UPOLS 卷积引擎
- [`jni/gmusic_hpss.h`](jni/gmusic_hpss.h)：C + ARM64 NEON 1024 点统一 STFT 引擎（四轨中值 HPSS + 24 段 Bark 掀窗帘 + 513 频点 Soothe 去毛刺 + DirAC 3D/顶棚高度 + 锁相谐波 BWE + Habets 盲去混响 + `<135 Hz` 低频相位对齐 + PAE 环境分离）
- [`jni/gmusic_aaudio.h`](jni/gmusic_aaudio.h)：动态 `dlopen("libaaudio.so")` AAudio MMAP 硬件低抖动独占无锁环缓输出

完整版本演进见 [CHANGELOG.md](CHANGELOG.md)，静态主题格式说明见 [EXTENSIONS.md](EXTENSIONS.md)。

## 构建与安装

在准备好 JDK、Android SDK（`aapt2`、`d8`、`zipalign`、`apksigner`）与 Android NDK（或本机 GCC/Clang）后，执行：

```sh
sh build.sh
```

构建产物位于 `build/G-music-2.40.apk`（版本号自动读取自 `AndroidManifest.xml`）。推送 `v*` 标签后 GitHub Actions 会自动使用 NDK 编译 `arm64-v8a` NEON 原生库、签名验签并发布到 GitHub Releases。

> 签名私钥与密码绝不提交到仓库，构建流程会严格校验 [`signing-certificate.sha256`](signing-certificate.sha256)。

## 回归验证

```sh
sh tests/check.sh
```

自动化校验覆盖全量编译、DEX 打包、静态包合规审计（[`tests/static-package-check.py`](tests/static-package-check.py)）以及 [`tests/UsbExclusiveCheck.java`](tests/UsbExclusiveCheck.java) 中的全链路音频与协议单测。物理 USB 小尾巴、蓝牙编码握手与系统电源策略仍建议在真机安装 APK 后实测确认。

## 许可证

本项目采用 [MIT License](LICENSE) 开源。
