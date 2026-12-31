# G music 更新日志

## 2.40（油管断连根治 + 顶刊护耳 2.0 + 顶刊八核音质终极版）

- **根治 YouTube 播到 1:00 附近触发 403 断点重连与 VPN 长连接抖动**（[YtClient.java](src/cn/pulse/player/YtClient.java)、[HttpAudioSource.java](src/cn/pulse/player/HttpAudioSource.java)、[TrackDownloads.java](src/cn/pulse/player/TrackDownloads.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)）：
  1. **5 客户端级联免 403 协议栈**：主用 `VISIONOS 1.02 / 1.03 / 1.01` 并携带标准 `X-YouTube-Client-Name/Version` 与 `Origin` 头，异常时按顺序自动轮换至带 `params:"2AMB"` 参数的 `ANDROID` 与 `IOS` 客户端，解决旧版裸 `IOS` 客户端在播放约 1 MiB（~60 秒）后触发 `googlevideo.com` 403 截断的问题；
  2. **`googlevideo` 原生 `&range=` 分块 + HTTP/1.1 Keep-Alive 长连接复用**：自动识别 `googlevideo.com/videoplayback` 并使用原生 `&range=start-end` 与 `&clen=` 解析，完整读完分块不再手动 `disconnect()` 拆掉 TLS 通道，大幅减少 VPN 环境下播 3 小时纯音乐的反复握手卡顿；
  3. **`itag` 锁定 + 3 轮跨客户端即时刷新**：断流重连时自动标记劣化客户端、锁定当前 `itag` 音频格式避免中途切编码，并在 403 时绕过冷却立即跨客户端刷新直链。
- **顶刊护耳 2.0（6 项临床声学防卫，不压闷音质真正护耳）**（[EarDoseMeter.java](src/cn/pulse/player/EarDoseMeter.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)、[SleepMode.java](src/cn/pulse/player/SleepMode.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)、[MainActivity.java](src/cn/pulse/player/MainActivity.java)、[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)、[ListeningStatsUi.java](src/cn/pulse/player/ListeningStatsUi.java)）：
  1. **高清动态护耳（去静态闷感）**：将旧版静态 `-2.1 / -2.6 dB` 削减改为 `-0.6 / -0.7 dB` 轻柔底垫，并自动联动 **513 频点 Soothe 级动态融峰**，正常乐段零闷感，仅对刺耳窄带尖峰定点融化；
  2. **`1.2 ms` 极速声学峰度尖峰防卫（早于人耳 30 ms 镫骨肌反射）**：在 `2.0–6.5 kHz` 耳蜗突触高危频段实时监测高波峰因数突发冲击，1.2 ms 内定点压制瞬态刺峰（最高 `-6.5 dB`），常规音乐零干预；
  3. **全通道安全音量锁 + `1.2 s` 防炸耳软起声**：安全音量上限不再仅限 USB 小尾巴，现已覆盖 **USB 独占 + 蓝牙耳机 + 有线耳机系统媒体音量**（插入耳机自动压限、硬件音量加键实时拦截）；开启护耳后起播与重连自动应用 `1.2 s` 平滑余弦软起声；
  4. **WHO-ITU H.870 实时 A 计权周声剂量计**：内置 IEC 61672 六级双线性 A 计权滤波器，按当前耳机灵敏度档案（IE 200 / 美人鱼 / 蓝牙 / 通用）估算实时 `dB(A)` 与近 7 日滚动 `Pa²·h` 声剂量百分比，支持一键切换 **成人 80 dB(A)** / **敏感 75 dB(A)** 参考标准；
  5. **连听 30 分钟耳蜗渐进减压 + 锁屏静默透气闭环**：连听满 30 分钟起每 15 分钟以 4 秒极缓斜坡微降 `-0.5 dB`（封顶 `-2.0 dB`）并轻柔收亮 `5.5 kHz`；达到久听阈值即使息屏也发出静默通知，通知栏/主屏横幅/调音台均可一键开启 **「暂停透气 5 分钟」** 实时倒计时，满 5 分钟自动清零回血；
  6. **耳机灵敏度校准的 ISO 226:2023 等响**：小音量补偿按高敏入耳（IE 200 / 美人鱼）与蓝牙耳机灵敏度差自动偏置，小声清晰不轰头。
- **顶刊八核音质终极版（4×2 对称矩阵 + 3 档全局力度 + 顶刊参数精调）**（[jni/gmusic_hpss.h](jni/gmusic_hpss.h)、[StemMixerEngine.java](src/cn/pulse/player/StemMixerEngine.java)、[MasteringEngine.java](src/cn/pulse/player/MasteringEngine.java)、[HrtfEngine.java](src/cn/pulse/player/HrtfEngine.java)、[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)）：
  1. **新增 3 大顶刊声学核**（纯 C/NEON 零 `libm` + Java 位一致同步）：**丝滑去毛刺**（513 频点 **Glasberg-Moore ERB 临界频带自适应步长** Soothe2 级动态融峰，连 `6–9 kHz` 宽金属齿音峰也能精准融化）、**贴耳去混响**（Habets 2009 / Lemercier 2024 **频率相关房间衰减** STFT 盲去混响 × Pulkki 扩散度门控，深清低中频闷尾同时留住高频空气感）、**箱体真下潜**（STFT `<135 Hz` 无 `atan2` 代数低频相位对齐 + `MasteringEngine` 零延迟锁相 `33–66 Hz` 超低潜基频合成与 `185 Hz` 去浑浊）；
  2. **3D 脱塞舞台升级顶棚高度感与正前方人声锚定**：DirAC 环境流对齐 Blauert **`7.6 kHz +1.8 dB` 顶棚高度带 / `10.6 kHz -1.8 dB` 后方消混淆谷**，并对正中直达人声加入 **2026 *JASA* 1000 Hz 前后异象修正**，主唱稳锁额头正前方不飘脑后；
  3. **对称 4×2 八核矩阵 + 右上角一键「力度：轻柔 0.65× / 标准 1.00× / 极致 1.45×」**：八大听感模式自动匹配最佳八核组合，纯原声直通与 A/B 对比 100% 逐位旁路。
- **睡眠 & 学习双模式「顶刊心理声学频段隔音盾」（0 MB 离线合成 + 音乐空隙自适应托底）**（[SleepAmbientEngine.java](src/cn/pulse/player/SleepAmbientEngine.java)、[SleepMode.java](src/cn/pulse/player/SleepMode.java)、[SleepModeUi.java](src/cn/pulse/player/SleepModeUi.java)、[StudyMode.java](src/cn/pulse/player/StudyMode.java)、[StudyModeUi.java](src/cn/pulse/player/StudyModeUi.java)）：
  1. **低频隔噪盾（暖棕噪 `<850 Hz` · 睡眠/学习双用）**：针对 2026《*SLEEP*》宾大试验（整夜 50 dBA 宽频粉红噪减损 REM）与 PMC12901012，采用采样率无关 `-6 dB/oct` 暖棕噪 + `36 Hz` 防压耳高通 + `63–320 Hz` 车流/空调/鼾声专攻曲线 + **3 阶 `850 Hz` 陡切低通**彻底切除 `>2 kHz` 易唤醒嘶声，低频声道相干不晕耳，支持叠歌或纯听；
  2. **语声隔音盾（LP-SSN 升级版 · 学习防人声）**：依据大阪大学石黑浩团队（*Frontiers* 2024, PMC10803579）升级 `35–135 Hz` 低频主导降烦躁 + `420 Hz` 元音共振峰 + `2.2–5.0 kHz` 辅音可懂度定向掩蔽 + 3 阶 `5.4 kHz` 零嘶声截止；
  3. **溪流隔音盾（自然水声 · 学习最护脑）**：依据 Haapakangas/Hongisto（*Frontiers* 2017, PMC5515102）与 DeLoach（*JASA* 2015）实证，0 MB 合成 `260 Hz–4.5 kHz` 稳态自然水流掩蔽人声，久听零烦躁不占工作记忆；
  4. **音乐空隙自适应底噪互补**：三种隔音盾叠加在纯音乐/歌曲下时，乐段响起轻让 `-2.8 dB` 不抢戏，进入安静音符空隙时平滑补满隔音层，防止外界说话声与车流声趁虚而入；
  5. **学习专注神经声学升级（40 Hz Gamma 乐音 + 空间静谧收敛 + 纯隔音盾潜意识律动）**（[StudyMode.java](src/cn/pulse/player/StudyMode.java)、[StudyModeUi.java](src/cn/pulse/player/StudyModeUi.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)）：依据 Yokota 等（*Front. Hum. Neurosci.* 2024, PMC10808749）新增 **「40 Hz 深度编码（Gamma 乐音）」**，仅对 `180 Hz–4.2 kHz` 钢琴/弦乐谐波频段施加柔和 `18%` 40 Hz 锁相调制，稳住低频与丝滑高频零嗡鸣（明确剔除千人试验结论不佳的双耳节拍）；学习模式期间自动收束极端左右拉扯声像（`Side ×0.80` / DirAC `×0.55`）降低视觉-听觉空间注意冲突，且纯听离线隔音盾时亦可同步叠加微弱 16 Hz / 40 Hz 潜意识节律。

## 2.30（一耳朵质变版：6 大顶刊声学引擎全开 + 5 颗白话直开开关与内联说明）

- **单层调音台新增「顶刊声学增强 · 一键直开」5 颗快捷开关 + 安静内联白话说明条**（[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)、[UsbExclusive.java](src/cn/pulse/player/UsbExclusive.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)）：
  - 直接放在「八大零重叠听感」正下方，点按即刻生效、零弹窗、零 Toast 打扰；每次点开或关闭，下方安静的说明条实时用大白话告诉你这一项具体改变了什么听感；
  - 8 大调音模式自动智能搭配对应引擎（升级后老配置自动一次性激活，第一首歌就能直接听出质变）；点「纯原声直通」或「原声 A/B 对比」时全部 5 项 + 耳机靶曲线 100% 逐位旁路。
- **6 大顶刊声学引擎（零第三方依赖、零增加延迟、纯 C/NEON + 64-bit Java）**：
  1. **耳蜗掀窗帘（24 段 Bark 人耳掩蔽感知 + 打击乐自适应 LTAS 自动母带）**（[jni/gmusic_hpss.h](jni/gmusic_hpss.h)、[StemMixerEngine.java](src/cn/pulse/player/StemMixerEngine.java)）：基于 Moore & Glasberg (*JASA*) 24 段 Zwicker 非对称耳蜗扩散掩蔽矩阵与 Pestana/Ma/Reiss (*JAES* 2013) / Elowsson (*AES* 2017) 打击乐条件 LTAS，自动削减闷糊共振峰并拉出被邻频盖住的人声与乐器细节，能量加权等响度归一化（绝不靠偷偷变大声糊弄耳朵）；
  2. **3D 脱塞舞台（2026 正前方 0° Haas 融合外化 + STFT DirAC 方位渲染）**（[HrtfEngine.java](src/cn/pulse/player/HrtfEngine.java)、[jni/gmusic_hpss.h](jni/gmusic_hpss.h)、[StemMixerEngine.java](src/cn/pulse/player/StemMixerEngine.java)）：结合 Wang (*Trends in Hearing* 2026) 正前方 0° Haas 窗口早期反射（将 0° 双耳相干度从 1.0 降至 ~0.57 让主唱真正走出脑外且零回声感）与 Pulkki DirAC (*JAES* 2007) 逐频点方位 Woodworth 绕头 ITD/ILD 衍射和 360° 真实厅堂包围，`<160 Hz` 低频保持锁相紧实；
  3. **高频开天窗（无 `atan2` 锁相 2× 谐波 + 瞬态剥离高频带宽延展）**（[jni/gmusic_hpss.h](jni/gmusic_hpss.h)、[StemMixerEngine.java](src/cn/pulse/player/StemMixerEngine.java)）：基于 Nagel & Disch (*IEEE ICASSP* 2009 / Fraunhofer eSBR) 与 Moliner/Välimäki (*DAFx* 2020)，纯代数复数平方锁相合成 10–20 kHz 真实二次谐波，配合频谱通量门限的瞬态起音空气感，B 站/流媒体立现通透高音、静音零底噪、无损音源自适应微润不刺耳；
  4. **压烂歌解放（Janssen 协方差 AR 反削波 + 三段相位一致动态重建）**（[DynamicRestorer.java](src/cn/pulse/player/DynamicRestorer.java)）：在零塌陷 Janssen (1986) 反削波之后，按 Walsh/Stein/Jot (*AES* 2011) 升级为 `<240 Hz / 240–3.2 kHz / >3.2 kHz` 三段相位一致自适应动态解放，对响度战口水歌同步恢复鼓点冲击（攻头回弹）与音符间黑背景（谷底微扩展），高动态古典自动让路；
  5. **模拟磁带味（2× 半带过采样 Jiles-Atherton 真实磁带磁滞 RK2 物理求解）**（[MasteringEngine.java](src/cn/pulse/player/MasteringEngine.java)）：基于 Jatin Chowdhury (*DAFx* 2019, Stanford CCRMA) 实时求解有状态磁滞微分方程（`M(H_up) != M(H_down)` 真实磁畴记忆），配 30 ips 录音棚磁头低频弹性与自然高频自擦润色，把刺耳数码感化作顺滑模拟密度；
  6. **IE 200（8 段）与 TRN 美人鱼（7 段）升级 2025 B&K 5128 扩散场靶曲线**（[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)）：遵循 Sean Olive (*JAES*) 盲听偏好模型，将两款主力耳机底层默认校正全面升级至 2025 B&K 5128 扩散场 `+1 dB/oct` 倾斜靶曲线（Vicanek 抗高频畸变滤波，直通模式自动旁路）。

## 2.20（顶刊声学参考版：10 项顶刊底层声学与学习纯音乐升级，主面板零增按钮）

- **底层 8 项顶刊声学引擎静默自动升级（主调音台零新增按钮与滑块，Bit-Perfect 与 A/B 原声直通 100% 保持逐位无损）**：
  1. **Vicanek (2016) 抗高频畸变模拟匹配双二阶滤波器**（[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[HrtfEngine.java](src/cn/pulse/player/HrtfEngine.java)）：全链路 EQ / 10 段 PEQ / ISO 226 / 耳廓 HRTF 全面切换至 Vicanek 模拟原型匹配公式，消除传统双线性变换在 44.1/48 kHz 下 10–20 kHz 空气感被挤压畸变的问题，并保持精确的提升/衰减互逆对称；
  2. **双耳暗色丝绒噪声（DVN）对侧早期反射外化**（[HrtfEngine.java](src/cn/pulse/player/HrtfEngine.java)）：将单点桌面反射升级为 16 抽头/耳（7.6–51.8 ms、~62% 对侧主导、280 Hz 高通保低频相干、4.4k/2.5k 两级暖墙低通）的真物理早期反射，全面覆盖 KEMAR 静态、60 Hz 动态头追与自定义 `.sofa` 头模，脱塞外化自然无金属感；
  3. **真实 SPL + 实时 LUFS 5 段 ISO 226:2023 等响补偿**（[LoudnessEngine.java](src/cn/pulse/player/LoudnessEngine.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)）：新增 `liveLufs()` 实时短时 K 计权响度接入，小声夜听与护耳模式自动联立音量挡位与曲目实时响度（`-22 LUFS` 古典与 `-6 LUFS` 流行区别对待），驱动精确 5 段 ISO 226:2023 曲线；
  4. **分频低互调缺失基频虚拟低音**（[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)）：按 Oo, Gan & Hawksford (JAES) 拆分为 40 Hz 与 71 Hz 双子带并各自包络归一化生成 `{2f, 3f, 4f}` 谐波，显著降低双低音叠加时的互调浑浊；
  5. **电平无关 Janssen (1986) 协方差 AR 最小残差反削波**（[DynamicRestorer.java](src/cn/pulse/player/DynamicRestorer.java)）：新增自适应平顶削波检测（不再局限于满幅，连 ReplayGain/B 站压低到 0.55–0.90 的削波平顶也能精准识别、且对干净正弦零误触），严格避开相邻削波提取干净上下文，通过 Cholesky 联立求解 Janssen 最小 AR 残差带状方程实现零塌陷补峰；
  6. **AES TD1008 蓝牙防爆峰与全链路真峰值护航**（[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)）：非前瞻 ISP 路径收紧至 `-3.0 dB` 硬件冗余，蓝牙自动按编码启用 `-1.5 dBTP`（LDAC/LHDC/aptX）或 `-2.0 dBTP`（SBC/AAC/LDAC 330k），开启手机端 HQPlayer 升频/DSD 前自动预留 `-1.5 dBTP`；
  7. **无爆音心理声学动态解掩蔽 EQ**（[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[UsbExclusive.java](src/cn/pulse/player/UsbExclusive.java)、[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)）：默认随调音模式静默开启（极客实验室内可一键关闭；Bit-Perfect 与睡眠模式零开销旁路），仅在人声中频存在时动态削减 215 Hz 浑浊堆积（独奏大提琴/贝斯不误伤），并仅对孤立 6.8 kHz 齿音瞬态精准压制；
  8. **2025 顶级期刊学习纯音乐声学引擎**（[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[HallFdnEngine.java](src/cn/pulse/player/HallFdnEngine.java)、[StudyMode.java](src/cn/pulse/player/StudyMode.java)、[StudyModeUi.java](src/cn/pulse/player/StudyModeUi.java)）：综合 2025 *Annals of the NYAS*、*Cognitive Research* 与 FUEL 听觉负荷模型，在学习专注模式中自动叠加 **双向宏观响度稳态器（轻托极弱乐段、稳压突响强音、纯静音零底噪抬升）**、`>1.8 kHz` 突变尖锐起音柔化、`220 Hz` 温润底托 / `9 kHz` 防疲劳滚降，以及更清晰不糊音符的 `0.78×` 维也纳厅混响比例。
- **极客实验室与耳道校准无感精进（复用旧入口，零界面负担）**：
  1. **STFT 直达声 / 环境声分离（PAE）**（[jni/gmusic_hpss.h](jni/gmusic_hpss.h)、[StemMixerEngine.java](src/cn/pulse/player/StemMixerEngine.java)、[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)）：复用 0 MB 纯 C/NEON 1024 点 STFT 管线实现 Avendano & Jot 声像安全的环境声提取（极客实验室折叠区 3 档胶囊：关 / 自然厅堂 / 全景氛围），居中人声与极左/极右干声零模糊，仅真实录音厅堂漫反射获得包围提升；纯 PAE 模式下跳过 9 帧中值排序省约 60% 算力；
  2. **独立左右耳道 HpTF 校准层 + 1/3 倍频程窄带粉红噪 + B&K 5128 参考目标**（[EarCalibration.java](src/cn/pulse/player/EarCalibration.java)、[EarCalibrationUi.java](src/cn/pulse/player/EarCalibrationUi.java)、[ParametricEq.java](src/cn/pulse/player/ParametricEq.java)）：60 秒耳道校准默认升级为不刺耳的 ANSI S1.11 1/3 倍频程窄带粉红噪探针（可一键切回纯正弦），支持双耳同步 / 仅左耳 / 仅右耳独立定位共振峰，并独立存为后置 HpTF 滤层（**绝不覆盖用户 PEQ**）；内置 PEQ 精选新增 **森海 IE 200 与 TRN 美人鱼 2025 B&K 5128 扩散场参考曲线**。

## 2.15（手机 + 平板多设备听歌时长精准相加：分设备 G-Counter CRDT 云同步账本）

- **多设备同账号听歌时长精准相加（零重复累加）**（[ListeningStats.java](src/cn/pulse/player/ListeningStats.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)、[ListeningStatsUi.java](src/cn/pulse/player/ListeningStatsUi.java)）：
  1. **分设备独立 G-Counter 槽位（Schema v2）**：每台设备首次初始化自动生成并持久化独立 `device_id`（存入 `listening_stats.xml`，不随云同步/备份覆盖），仅写入自身账本槽位；云端同步与 JSON 备份合并时按设备维度分别取单调 `Math.max`（100% 幂等、满足交换律与结合律），汇总展示时对所有设备精确求和——**同一天手机听 40 分钟 + 平板听 30 分钟，双端同步后均准确显示 70 分钟**，且离线并行听歌后反复同步零膨胀；
  2. **老版本无缝升级与混版防重算**：从 v2.13/v2.14 升级到 v2.15 时，已有的共享历史数据自动迁入公共 `"_"` 槽位（手机和平板都升级后通过 `Math.max` 去重，绝不把升级前历史算两遍，此后各自新增时长精确相加）；若某台旧设备尚未升级仍上传 v1 快照，新端自动以单调 `floor` 兜底（`max(floor, sum(devices))`）彻底杜绝双倍虚增，同时 v2 快照仍输出顶层汇总字段供旧版无缝读取；
  3. **单日 24 小时物理封顶与多端状态提示**：跨设备同日求和依然严格封顶 24 小时，保证柱状图与日均时长合理；双设备及以上合并后，统计页「累计总时长」下方自动显示「已汇总 N 台设备」。

## 2.14（v2.13 全链路深度体检修复：6 项 P0 + 8 项 P1 缺陷根治与声学/交互打磨）

- **P0 睡眠模式可靠性、息屏音量锁与安全还原根治**（[PlayerService.java](src/cn/pulse/player/PlayerService.java)、[SleepMode.java](src/cn/pulse/player/SleepMode.java)、[UsbDacDriver.java](src/cn/pulse/player/UsbDacDriver.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)）：
  1. **修复杀进程冷启动「僵尸睡眠模式」永不恢复**：`PlayerService.onCreate()` 不再被 `sleepTimerActive()` 误拦，次日重启强制完整还原白天音量并清除挂起睡眠状态；`onDestroy()` 同步兜底还原；
  2. **修复退出睡眠模式后 USB DAC 音量卡死在 35%**：新增 `applyRestoredUacVolume()` 直推底层硬件与浮点增益，彻底消除 `clamped == prev` 提前返回导致的真机不恢复；`UsbDacDriver` 握手起播音量与 `SleepMode.effectiveUacCap()` 同步对齐；
  3. **消除睡眠还原误炸外放喇叭风险**：快照增加外接设备状态与实际限幅标记（仅在确实压低系统音量、外接路由未变且未被手动上调时才还原系统音量），避免夜间拔掉耳机/蓝牙后次日手机外放突然拉满；
  4. **补齐息屏 / 后台 / 弹窗态系统音量锁**：服务层监听 `VOLUME_CHANGED_ACTION` 并在 `sleepTick` 周期兜底限幅，非 USB 蓝牙/有线/外放链路在锁屏翻身误按音量加时也能立刻拦住；
  5. **修复外放保护与 A/B 对比清空睡眠/学习层**：`HiFiDsp.Processor` 新增 14 参 `speakerSafe` 重载，外放时仅屏蔽耳机 EQ/声场/卷积等易破音模块，完整保留睡眠防惊醒、学习稳态/去人声/16Hz 幅调与声景混音；开启睡眠/学习模式自动解除 A/B 原声旁路；
  6. **堵住纯声景整夜无限播放与空队列幽灵音流**：拦截纯声景状态下的「播完本首」、修正 `stopAfterCurrent` 跳过有限倒计时的边界，以及 `play(n)`/`next()`/`removeTrack()` 在空队列下残留无法暂停的幽灵纯声景。
- **P1 音频爆音、后台耗电与统计/云同步数据完整性修复**（[PlayerService.java](src/cn/pulse/player/PlayerService.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)、[ListeningStats.java](src/cn/pulse/player/ListeningStats.java)、[CloudAccount.java](src/cn/pulse/player/CloudAccount.java)、[LibraryBackup.java](src/cn/pulse/player/LibraryBackup.java)）：
  1. **消除 1 Hz 通知/写盘风暴**：`sleepTick` 仅在分钟变化或进入淡出阶段才刷新前台通知与持久化，听歌时长账本迁至独立 `listening_stats.xml`（自动无感迁移旧键）并采用 30 秒批量写盘 + 暂停/切歌/退后台/云同步立即 `flush()`，彻底不再每 1 秒重写整份 `library.xml`；
  2. **根治 AAudio 停播 5ms 爆音与渐弱切歌回弹**：定时归零后不再向仍在排空的实时音频流瞬间回写 `1.0f` 增益；`buildAudioTrack()` 起播初值纳入 `sleepGain`；`AUDIOFOCUS_GAIN` 恢复焦点保留淡出增益；DSD 在睡眠/渐弱期自动走 PCM 浮点管线实现平滑淡出；
  3. **修复首次云同步丢失本地统计 & 日均超过 24 小时**：`CloudAccount.mergeSnapshots(local, null)` 完整保留本地 `listeningStats`；`ListeningStats` 改用 `java.time` 修复夏令时午夜回拨丢时、增加 2000 年前异常时钟防护、拆分 `recordedDaysMs` 与 `legacyMs` 让日均时长恒 `<= 24h`，并新增单调 `legacyBeforeKey` 水印、旧版备份历史基线补齐及累计 60 秒自动触发云同步。
- **P2 声学纯度与全界面细节打磨**（[SleepAmbientEngine.java](src/cn/pulse/player/SleepAmbientEngine.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[UsbExclusive.java](src/cn/pulse/player/UsbExclusive.java)、[FloatingLyrics.java](src/cn/pulse/player/FloatingLyrics.java)、[VivoAtomicBridge.java](src/cn/pulse/player/VivoAtomicBridge.java)、[SleepModeUi.java](src/cn/pulse/player/SleepModeUi.java)、[StudyModeUi.java](src/cn/pulse/player/StudyModeUi.java)、[ListeningStatsUi.java](src/cn/pulse/player/ListeningStatsUi.java)、[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)、[MainActivity.java](src/cn/pulse/player/MainActivity.java)、[FocusActivity.java](src/cn/pulse/player/FocusActivity.java)）：
  1. **声学精校**：`SleepAmbientEngine` 7 阶粉红噪声极点与雨滴概率升级为采样率无关公式（44.1k–384kHz 听感完全一致）；`AdvParams.hash()` 排除 `ambientMixPct` 并跳过遥测重置，彻底消除拖动声景比例滑杆时的 12ms 卡顿；睡眠柔音期自动停用 `nightAir`（+2.4dB@11.2kHz）与向上响度均衡避免互搏；补齐单声道声景混音与 Biquad 关闭清零；
  2. **纯声景与全端 UI 一致性**：桌面悬浮歌词与 vivo 原子随身听本地曲库排除 `ambient:*`；通知栏/媒体中心在纯声景下隐藏红心与无效进度拖动；横屏专注页支持纯声景单击暂停、睡眠时自动释放常亮锁屏；主屏调音徽标与调音台准确区分「睡眠音量锁 / 护耳上限」并显示睡眠/学习叠层；睡眠面板拆分轻量 1 秒状态刷新消除重绘抖动，学习面板点击「原声」不再误启动学习模式。

## 2.13（循证耳机睡眠模式 + 神经科学学习专注模式 + 全周期听歌时长统计）

- **循证耳机睡眠模式与定时**（[SleepMode.java](src/cn/pulse/player/SleepMode.java)、[SleepAmbientEngine.java](src/cn/pulse/player/SleepAmbientEngine.java)、[SleepModeUi.java](src/cn/pulse/player/SleepModeUi.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)）：
  1. **严控有限定时与 2 分钟平滑淡出**：整合原有定时停止为「睡眠模式与定时」，默认 30 分钟、上限 120 分钟（严禁整夜连续播放噪声影响 REM 深睡），最后 2 分钟按平滑心理声学曲线 `r^2.2` 淡出至无声并自动释放 USB 小尾巴供电；
  2. **防惊醒柔音与翻身误触音量锁**：以无损实时叠层方式自动压平切歌突响、启用 `-3.0 dBTP` 砖墙护峰、4.5 kHz 柔和滚降与 HPSS 鼓点柔化（`-6.0 dB`），不改写用户白天调音预设；联动 USB 与系统媒体音量上限锁（默认 35%），在主屏与横屏专注页拦截翻身误触音量加键；
  3. **0 MB 离线实时助眠声景（可叠歌 / 可纯听）**：新增无锁零 GC 立体声合成引擎，支持 **0.1Hz 呼吸海浪（4 秒轻涨 / 6 秒缓退）**、**自然轻雨声** 与 **极柔粉红噪（3.6kHz 柔低通）**，直接复用单输出管线（与 USB 独占 / AAudio / 蓝牙零冲突）；
  4. **醒来自动还原与跨进程防丢保护**：开启前将白天 USB 与系统音量快照落盘，定时结束、手动退出或整夜后台被杀后次日启动均自动恢复白天听感与音量。
- **神经科学学习专注模式（克制 4 项声学调节，零冗余番茄钟）**（[StudyMode.java](src/cn/pulse/player/StudyMode.java)、[StudyModeUi.java](src/cn/pulse/player/StudyModeUi.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[UsbExclusive.java](src/cn/pulse/player/UsbExclusive.java)）：
  1. **稳态抗干扰与久听护耳**：实时叠层压平切歌突响、缓解 3.4k/7.2k 耳道疲劳并轻度柔化强鼓点（`-2.5 dB`），与睡眠模式自动互斥，退出 100% 还原白天调音；
  2. **歌词人声退隐（3 档）**：复用 0 MB 四轨物理分轨引擎，提供「原声 / 柔化人声 `-7.5 dB` / 仅留伴奏 `-12 dB`」，听熟悉歌单时大幅降低歌词抢占阅读工作记忆；
  3. **可选 16Hz 神经锁相（默认关闭）**：基于 *Commun. Biol.* 2024 研究实现平滑正弦 16 Hz 快速幅调（关闭 / 轻度 14% / 标准 24%），走神日可选开启；
  4. **宿舍 / 自习室语声掩蔽（SSN）**：内置低音语声频谱掩蔽（`<140 Hz` 暖底、`>5.6 kHz` 滚降、`3.2 kHz` 辅音掩蔽轮廓）与自然轻雨声，支持叠在音乐下方或纯听掩蔽声景。
- **全周期听歌时长统计与云端合并**（[ListeningStats.java](src/cn/pulse/player/ListeningStats.java)、[ListeningStatsUi.java](src/cn/pulse/player/ListeningStatsUi.java)、[ListeningHistory.java](src/cn/pulse/player/ListeningHistory.java)、[ListeningSession.java](src/cn/pulse/player/ListeningSession.java)、[LibraryBackup.java](src/cn/pulse/player/LibraryBackup.java)、[CloudAccount.java](src/cn/pulse/player/CloudAccount.java)）：
  1. **独立自然日账本与无损迁移**：独立于「清除推荐记录」存储，老版本已有历史总时长自动一次性迁移进累计基线；按本地午夜 00:00 精准切分跨夜会话，自动排除纯声景播放且单日封顶 24 小时；
  2. **极简暗色数据视图**：清晰呈现 **今日 / 本周（周一至今）/ 本月 / 本年度 / 累计总时长**、学习专注累计时长、活跃天数与日均、WHO 周度护耳参考、自定义 Canvas 近 7 日分布柱状图以及可点击直播的常听 Top 5；
  3. **备份与端到端云同步兼容**：本地 JSON 备份与 AES-256-GCM 加密云同步新增 `listeningStats` 可选字段，采用单调 `Math.max` G-Counter 合并，100% 向下兼容旧版备份与云端快照。

## 2.12（USB 小尾巴播歌关机根因根治 + 全仓库 11 组安全/稳定性大排查修复）

- **P0 根治插 USB 小尾巴点击播放立即关机 / 硬件爆音风险**（[jni/gmusic_uac.c](jni/gmusic_uac.c)、[UsbDacDriver.java](src/cn/pulse/player/UsbDacDriver.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)）：
  1. **切断保活轨与 UAC 抢占内核冲突**：`uacKeepAliveTrack` 严格绑定至手机内置扬声器（`TYPE_BUILTIN_SPEAKER`），绝不再路由到 USB 音频驱动；同时在 `uacOpening` 接管前与 `closeUacSession` 释放前立刻暂停保活轨，并加入插入 USB 小尾巴后的 `450ms` 枚举稳态等待，彻底避免与高通/联发科 `snd-usb-audio` / QMI USB Audio Offload 并发解绑引发内核崩溃或 PMIC 重启；
  2. **移除对等时端点的非法 `USBDEVFS_CLEAR_HALT`**：遵循 USB 2.0/3.0 §9.4.5 规范，等时端点（ISO OUT / Feedback IN）无 STALL 语义，移除 `nativeOpen` 中非法 `CLEAR_HALT` ioctl，防止触发高通 xHCI 主控端点复位异常；
  3. **消除小尾巴瞬态 0 dB 满幅功放浪涌与 EP0 并发风暴**：`UsbDacDriver.probeAndInitFeatureUnit()` 在启动 12-URB 数据线程前直接把 DAC 硬件音量写入安全目标值（不再先拉到 `0 dB` 最大值再二次下压），并按 `deviceId` 缓存描述符规格，彻底消除诊断页 1 秒轮询在主线程反复 `openDevice()`；
  4. **禁止 AAudio MMAP Exclusive 误接管 USB 设备**：UAC 回落时若当前路由仍为 USB 设备，自动绕过 AAudio MMAP 独占，规避部分高通机型 USB ADSP MMAP 异常。
- **修复高频崩溃、Android 12–15 合规与后台耗电**（[PlayerService.java](src/cn/pulse/player/PlayerService.java)、[FloatingLyrics.java](src/cn/pulse/player/FloatingLyrics.java)、[AndroidManifest.xml](AndroidManifest.xml)、[UsbExclusive.java](src/cn/pulse/player/UsbExclusive.java)）：
  1. **vivo 原子随身听红心防崩**：为 `VivoAtomicBridge.ARG_COMPAT_RATING` 解析增加 `RuntimeException` 兜底，防止跨进程 `BadParcelableException` 崩溃；
  2. **Android 8–15 媒体按键前台服务合规**：`ACTION_MEDIA_BUTTON` 唤醒未起播时也完成 `startForeground()` 合约再安全退出，避免 `ForegroundServiceDidNotStartInTimeException`；
  3. **Android 12–15 悬浮歌词锁定触摸穿透修复**：锁定态动态限制窗口 `alpha <= 0.8f`（并尊重系统 `InputManager.getMaximumObscuringOpacityForTouch()`），恢复切微信/其他 App 打字穿透；
  4. **主屏单实例 + 冷启动异步预载 + 头追省电**：`MainActivity` 设为 `singleTop` 且通知/媒体会话 Intent 携带 `SINGLE_TOP | CLEAR_TOP`；`Convolver` / `SofaHrtf` 预载移出主线程消除冷启动掉帧；头追陀螺仪仅在开启 HRTF 且实际播放时启动，暂停自动休眠；状态文案仅在 HRTF 开启时显示 `· 60Hz头追`。
- **修复局域网 WebDAV 备份丢失、WebDAV 安全漏洞与手动换源覆盖**（[LibraryBackup.java](src/cn/pulse/player/LibraryBackup.java)、[PlaylistStore.java](src/cn/pulse/player/PlaylistStore.java)、[ListeningHistory.java](src/cn/pulse/player/ListeningHistory.java)、[WebDavClient.java](src/cn/pulse/player/WebDavClient.java)、[HttpAudioSource.java](src/cn/pulse/player/HttpAudioSource.java)、[PlaylistImporter.java](src/cn/pulse/player/PlaylistImporter.java)、[CoverArt.java](src/cn/pulse/player/CoverArt.java)）：
  1. 放行无内嵌凭据的局域网 `http://` WebDAV 曲目链接，同时本地歌单/历史加载改为逐条容错，彻底修复存了局域网歌曲后重启/云同步被整库清空的问题；
  2. WebDAV 密码接入 `CloudAccount` Android Keystore 加密存储（旧明文自动无感迁移）；同源校验严格比对 `scheme + host + port`（防子域/异端口凭据泄漏）；TLS 增加主机名验证并禁止 `https→http` 降级跳转；PROPFIND/响应体在读循环内硬限 4 MB 防 OOM，支持含中文/Unicode 路径；
  3. `HttpAudioSource` 改为手动 6 跳重定向（支持 Alist 常见的 `http→https` 跳转，跨源自动剥离 `Authorization`/`Cookie`，严禁同源 `https→http` 认证降级）；
  4. 手动选定的自动音源增加 `manual:` 标记，不再因码率 `< 175k` 被自动重新解析覆盖；封面磁盘写入改用 `COVER_IO_LOCK` + 原子重命名，超限时做局部裁剪不再全量清库。
- **修复缓存 OOM/误删、60 秒耳道校准与弹窗/构建收口**（[AudioDiskCache.java](src/cn/pulse/player/AudioDiskCache.java)、[SofaHrtf.java](src/cn/pulse/player/SofaHrtf.java)、[EarCalibrationUi.java](src/cn/pulse/player/EarCalibrationUi.java)、[MainActivity.java](src/cn/pulse/player/MainActivity.java)、[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)、[MoreMenuSheet.java](src/cn/pulse/player/MoreMenuSheet.java)、[UiStyle.java](src/cn/pulse/player/UiStyle.java)、[build.sh](build.sh)、[jni/gmusic_hq.h](jni/gmusic_hq.h)、[jni/gmusic_conv.h](jni/gmusic_conv.h)、[jni/gmusic_hpss.h](jni/gmusic_hpss.h)、[jni/gmusic_aaudio.h](jni/gmusic_aaudio.h)）：
  1. 离线音频缓存写队列限定容量 1（`DiscardOldestPolicy` 防多首 48 MB 内存堆积 OOM），将 `.tmp` 写盘与 `fsync` 移出全局锁并保护正在播放/写入文件不被淘汰；`SofaHrtf.preload()` 修复 `FileInputStream` 句柄泄漏；
  2. 60 秒耳道校准进入时主动释放 USB 独占归还给系统音轨，让 USB 耳机直接听到扫频纯音，并将测试音线程设为守护态且切后台/关闭瞬间立即刹停；
  3. `MainActivity` 统一托管全部弹窗（含底部毛玻璃面板）、暂停清理钩子与导入回调，补齐 `isFinishing()/isDestroyed()` 防护，消除窗口泄漏与 `BadTokenException`；
  4. `build.sh` 本机 freestanding 编译补齐 `/system/lib64/libdl.so` 链接，4 个原生头文件增加 `__has_include(<stdlib.h>)` 与 `realloc`/`memmove` 声明。

## 2.11（v2.10 智能调音与调音台全链路专项修 bug）

- **修复无缝切歌（Gapless）与智能调音竞态**（[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)）：`armAutoTune` 与声学回调严格绑定目标曲目 `trackUrl`，无缝拼接切入下一首瞬间先停听上一首会话，`onAutoTuneResult` 校验 `trackUrl` 匹配当前曲目才生效写缓存，彻底杜绝跨曲污染缓存。
- **修复 B站 / YouTube 延迟解析元数据未触发智选与空队列残留**（[PlayerService.java](src/cn/pulse/player/PlayerService.java)）：异步拉回真实标题/作者/分集 URL 后自动补跑 0ms 智能识别；清空队列同步清掉 `smartDecision`，冷启动暂停态预载已记忆的智选标签。
- **修复「深夜小音量补低频」清空主模式高亮 & 进阶调音滑块接管**（[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)）：新增 `HiFiDsp.setNightLoudness()` 保留当前八大模式高亮且勾选态读取实际生效配置；「10段PEQ与专业调音」统一以当前生效配置起步并在拖动时实时接管（不覆盖已导入 PEQ）；统一收拢 `HiFiDsp.resetBitPerfect()`（补齐 `abVer++` 及分轨/头追/线性相位重置）并移除 `compactButtonLabel()` 旧 16 模式特判。
- **主屏调音按钮防截断 & 诊断页同步智选状态**（[MainActivity.java](src/cn/pulse/player/MainActivity.java)、[UsbExclusive.java](src/cn/pulse/player/UsbExclusive.java)）：主屏左下角按钮扩宽至 `118dp` / `11sp`，完整显示 7 字「智选·旗舰揭纱」/「已锁·维也纳厅」不省略；「完整硬件链路与实时诊断」同步反映当前智选生效模式与 FDN 状态。

## 2.10（按歌自动智选调音 + 八大零重叠 4×2 高对比听感 + 单层零弹窗调音面板）

- **按歌自动智选调音（双层零依赖抗误判引擎）**（[SmartAutoTuner.java](src/cn/pulse/player/SmartAutoTuner.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)）：
  1. **第一层（0ms 秒切）**：优先读取本首手动锁定偏好与历史识别记忆，其次按严格词界/精确歌手名匹配曲风（彻底避免 `Forever / Believe / Shadow / Mona Lisa / How Do I Live` 等英文常见词误判）；
  2. **第二层（防前奏误判实时声学指纹）**：在 DSP 之前对原始立体声 PCM 按 50ms 窗口分 5 频段与中/侧能量实时追踪，内置 **VAD 静音门限（`< -38.4 dBFS` 自动跳过）**，无视流行歌前奏静音或弱音气声；
  3. **非对称双阶段判定**：第 1 阶段（有效发声满 6 秒）仅锁定强特征动态曲风（电音炮王 / ACG燃曲 / 清甜人声 / 醇厚胆机），**严禁提早误判纯音乐**；第 2 阶段（有效发声满 18 秒，副歌/主歌权重 2.5×）确认持续无明显人声调制且动态宽裕时才切入「维也纳厅」，日常流行稳稳留在「旗舰揭纱」；
  4. **单首手动覆盖不污染全局**：开启智选后若对某首歌手动点了别的模式，自动只锁定该首并记忆，下一首继续自动智选，并支持一键「恢复智选」。
- **16 模式去重重构为「八大零重叠」4×2 高对比声学矩阵**（[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)）：
  - 彻底合并过去听感接近的重复项，精炼为 **旗舰揭纱 / 醇厚胆机 / 维也纳厅 / 全景声场 / 清甜人声 / 电音炮王 / ACG燃曲 / 黑胶夜听** 8 档一耳朵立辨差距的模式（`4×2` 布局），旧版 16 模式配置在 `TUNING_VER = 210` 自动按语义无痛迁移。
- **单层暗黑毛玻璃调音面板 · 零嵌套弹窗 · 零 Toast 打扰**（[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)、[MainActivity.java](src/cn/pulse/player/MainActivity.java)、[UsbExclusive.java](src/cn/pulse/player/UsbExclusive.java)）：
  - 重构为底部滑出式单层面板：顶部一键「按歌自动智选调音」状态条 + 4 档耳机胶囊 + `4×2` 八大听感 + 单行分轨快捷胶囊 + 日常 3 开关；快速微调与进阶发烧实验室（HQPlayer / 360° HRTF 头追 / FDN / 反削波 / 4096 线性相位）全部页内折叠胶囊直切，彻底告别每点一次就弹确认框和顶部/底部 Toast 刷屏。

## 2.01（v2.00 底层稳定性与能效专项精修）

- **AAudio MMAP 独占完善：5ms 防爆音包络 + 暂停硬件休眠 + 静默切路由**（[jni/gmusic_aaudio.h](jni/gmusic_aaudio.h)、[AAudioOutput.java](src/cn/pulse/player/AAudioOutput.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)）：
  1. 在 AAudio 实时回调内加入 5ms C¹ 平滑淡入/淡出包络及欠载尾部衰减，高敏入耳（如 IE 200）暂停/恢复零“咔哒”声；
  2. 暂停淡出完成后在音频工作线程自动调用 `AAudioStream_requestPause()` 休眠硬件 MMAP 流（恢复播放即时唤醒），显著降低后台暂停耗电并避免长期占住低延迟通道；
  3. 拔耳机/连蓝牙触发 AAudio 断开时走 80ms 静默路由重建（且拔耳机 `BECOMING_NOISY` 会安全刹停不外放），彻底消除误报“网络波动重连”，连续异常时自动本会话回落 `AudioTrack`。
- **48kHz 系列音源走 USB 原盘 DSD64/128 零漂移精确衔接**（[jni/gmusic_hq.h](jni/gmusic_hq.h)）：
  - 当 48/96/192 kHz 升频至 176.4/352.8 kHz 产出奇数个中间采样用于 `DSD_U32_BE`（DSD64/128）打包时，改用 1 帧立体声跨包暂存衔接，彻底消除末尾重样与长曲时基漂移。
- **HPSS 物理分轨 ARM64 NEON 向量化 + 曲尾 2048 帧延迟精确对齐**（[jni/gmusic_hpss.h](jni/gmusic_hpss.h)、[StemMixerEngine.java](src/cn/pulse/player/StemMixerEngine.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)）：
  1. 以 ARM64 NEON 4 路并行硬件 `vsqrtq_f32`、无分支 19 步中值排序网络 `gm_median9_x4`、分段连续旋转因子 FFT 蝶形及 NEON 窗函数/重叠相加替换原标量双精度循环，大幅降低分轨算力与发热；
  2. 在 `HiFiDsp.latencyFrames()` 补计分轨引擎的 2048 帧 STFT 缓冲延迟，确保开启分轨时曲尾最后 ~43ms 余音完整播完不截断。
- **空间耳机热插拔头追自动接管**（[HeadTracker.java](src/cn/pulse/player/HeadTracker.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)）：
  - 在 Android 13+ 注册 `SensorManager.DynamicSensorCallback`，先开开关再连空间耳机可自动升格接管耳机 IMU，断开后平滑回落机身陀螺仪并实时刷新界面状态。
- **标签与菜单副标题同步修正**（[LocalSongReader.java](src/cn/pulse/player/LocalSongReader.java)、[MainActivity.java](src/cn/pulse/player/MainActivity.java)）：
  - 修正本地导入 DSD256 母带被误标为 `"DSD128 母带"` 的问题，并同步更新「更多」面板的 Hi-Fi 副标题。

## 2.00（次世代原生声学大版本：手机 HQPlayer / 4s 卷积与 4096 阶线性相位 / AAudio MMAP + 蓝牙编码 / 0MB 四轨分轨 / `.sofa` + 60Hz 头追）

- **手机端 HQPlayer 引擎与 UAC2 原生 Raw DSD 直通**（[jni/gmusic_hq.h](jni/gmusic_hq.h)、[HqUpsamplerEngine.java](src/cn/pulse/player/HqUpsamplerEngine.java)、[UsbDacDriver.java](src/cn/pulse/player/UsbDacDriver.java)、[NativeLosslessDecoder.java](src/cn/pulse/player/NativeLosslessDecoder.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)）：
  1. 新增纯 C + ARM64 NEON **1024 阶 Apodizing Kaiser-Bessel Poly-Sinc** 整数倍升频引擎（最高 384 kHz，实测 0–20 kHz SNR 150.7 dB）；
  2. 新增 5 阶（DSD64，116.0 dB）与 7 阶（DSD128/256，151.7 dB）CIFF 谐振零点实时 PCM→DSD Σ-Δ 调制器，并在调制前以 32-bit 浮点无损控音；
  3. 完整解析 UAC2 `bmFormats & 0x80000000` 原生 Raw `DSD_U32_BE` 描述符，同时支持原生 `.dsf`/`.dff`（含 DSD256）及实时调制 DSD 硬件直通，不支持时自动平滑降级 DSD256→128→64→DoP v1.1→高精度 PCM。
- **4 秒真脉冲 C+NEON UPOLS 卷积 + 4096 阶零相移线性相位校正**（[jni/gmusic_conv.h](jni/gmusic_conv.h)、[Convolver.java](src/cn/pulse/player/Convolver.java)）：
  1. 2×2 真立体声分区卷积迁移至纯 C + ARM64 NEON，分区上限扩至 `MAX_PARTS = 192`（196,608 阶 / 4.096 秒 @ 48 kHz），外部 `.irs`/`.wav` 脉冲导入上限提至 24 MB；
  2. 新增 **4096 阶严格 Type-I 对称零相移线性相位 FIR** 与 3071 样本精确干湿同相叠加（零 42ms 前置回声与梳状滤波）。
- **非 USB 第二条独占通路（AAudio MMAP）+ 蓝牙真实编码监测**（[jni/gmusic_aaudio.h](jni/gmusic_aaudio.h)、[AAudioOutput.java](src/cn/pulse/player/AAudioOutput.java)、[BluetoothInspector.java](src/cn/pulse/player/BluetoothInspector.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)）：
  1. 动态加载 `libaaudio.so` 为有线/手机直推开启低抖动 AAudio MMAP 独占直通，失败时无感回落 `AudioTrack`；
  2. 权限安全读取蓝牙 A2DP 真实协议与码率（LDAC 990k/660k/330k/ABR、LHDC、aptX HD/Adaptive、AAC、SBC），检测到带宽降级（如 LDAC 330k / SBC）自动联动防闷高频补偿。
- **0 MB 实时四轨物理分轨调音台**（[jni/gmusic_hpss.h](jni/gmusic_hpss.h)、[StemMixerEngine.java](src/cn/pulse/player/StemMixerEngine.java)、[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)）：
  1. 纯 C 1024 点 75% 重叠 STFT 中值滤波 HPSS + 居中频谱分离（COLA 128.6 dB），零 AI 模型体积；
  2. 提供人声、和声弦乐、鼓点瞬态、伴奏声场外扩 4 根实时滑块及 5 套一键模式（含一键伴奏、人声浮雕防闷、学习柔化鼓点、瞬态鼓点）。
- **真 AES69 HDF5 `.sofa` 个人头模导入 + 60 Hz 360° 空间头部追踪**（[SofaHrtf.java](src/cn/pulse/player/SofaHrtf.java)、[HeadTracker.java](src/cn/pulse/player/HeadTracker.java)、[HrtfEngine.java](src/cn/pulse/player/HrtfEngine.java)、[MainActivity.java](src/cn/pulse/player/MainActivity.java)）：
  1. 零第三方库纯 Java 解析二进制 HDF5 v0/v2（连续与 deflate 分块）`.sofa` 及 JSON/WAV HRIR，ITD 对齐 360° 插值；
  2. 接入 Android 13+ 空间耳机动态 `TYPE_HEAD_TRACKER` IMU 与手机 60 Hz 陀螺仪，支持 360° 动态转头声像锁定与一键归中回正。

## 1.50（参考级声学架构：16 路 FDN 厅堂 / KEMAR 真双耳 / 60 秒耳道校准 / 反削波 / 纯 C FLAC+DSD DoP / WebDAV NAS）

- **16 路 FDN 厅堂余韵引擎**（[HallFdnEngine.java](src/cn/pulse/player/HallFdnEngine.java)）：突破 0.34s 短混响上限，以 16 路 Hadamard 反馈延迟网络 + 空气吸收滤网提供 1.9 秒黄金维也纳大厅与音乐厅自然长尾。
- **KEMAR 真双耳颅外声场**（[HrtfEngine.java](src/cn/pulse/player/HrtfEngine.java)）：物理级 ITD + 耳廓廓形外化（±30° 监听三角 / ±40° 宽幕音场），支持头围比例与耳廓深度个人微调。
- **60 秒交互式耳道校准 & 实时反削波微动态重建**（[EarCalibrationUi.java](src/cn/pulse/player/EarCalibrationUi.java)、[DynamicRestorer.java](src/cn/pulse/player/DynamicRestorer.java)）：支持扫频查找个人耳道共振峰生成专属校准曲线，并对响度战争削波母带做实时插值修复与微动态展开。
- **纯 C 无损硬解 & WebDAV / NAS 曲库**（[jni/gmusic_dec.h](jni/gmusic_dec.h)、[NativeLosslessDecoder.java](src/cn/pulse/player/NativeLosslessDecoder.java)、[WebDavClient.java](src/cn/pulse/player/WebDavClient.java)、[WebDavBrowserUi.java](src/cn/pulse/player/WebDavBrowserUi.java)）：纯 C RFC 9639 16/24-bit FLAC、WAV 16/24/32-bit 与 DSD64/128 DoP v1.1 硬件直通；新增 Alist / 群晖 / Nextcloud WebDAV 远程无损浏览与直播。

## 1.46（16×4 全矩阵 64 组合系统性声学排错校准）

- 逐项排查 16 大师模式 × 4 耳机档位（通用 / IE 200 / TRN 美人鱼 / 蓝牙）全矩阵：根治蓝牙档位低频叠加与高频重复抬升、修正 TRN 美人鱼 220Hz 堆积、拉齐各模式响度落差并校准 2×2 声场左右对称性，版本号升至 `TUNING_VER = 146` 自动刷新旧配置。

## 1.45（维也纳金色大厅 2.0 · 学习纯音乐专项优化）

- 重制「维也纳厅」340ms 双频空气吸收丝绒声场与 21.3ms 黄金木质早期反射（ITDG），优化钢琴泛音与弦乐光泽，专为学习听纯音乐/古典打造且久听零疲劳。

## 1.44（护耳听力保护系统）

- 新增一键护耳模式（[UsbExclusive.java](src/cn/pulse/player/UsbExclusive.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)）：柔化 3.4k/7.2k 听觉疲劳峰、轻柔外化降脑内压迫、切歌防突响稳压 + `-2.5 dBTP` 尖峰护盾、USB 独占安全音量上限（60/70/80%）与 WHO 60/60 连续戴耳机久听提醒。

## 1.43（PCHIP 样条 FIR、零互调甲类胆味与无梳状声场）

- 耳机目标曲线 FIR 改用单调 PCHIP 三次样条消除频响纹波；重做零互调失真甲类胆机谐波、带齿音保护的揭纱解析与防梳状滤波空间算法。

## 1.42（96-Tap Kaiser-Sinc 重采样与 DSEE 相位对齐）

- 音频重采样由 32-Tap 升级为 96-Tap 线性/最小相位 Kaiser-Sinc 滤波器，同步完成 DSEE 2.0 支路相位对齐与 16 模式精细听感打磨。

## 1.41（手势切歌、主屏长按 A/B 对比与调音台细节打磨）

- **主屏与横屏专注页交互升级**（[PulseView.java](src/cn/pulse/player/PulseView.java)、[MainActivity.java](src/cn/pulse/player/MainActivity.java)、[FocusActivity.java](src/cn/pulse/player/FocusActivity.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)）：
  1. 竖屏主界面与横屏影院专注页的可视化区域全面支持 **左右滑动切歌**（带防误触水平判定与轻触震动反馈），横屏看旋转 CD 时不用退出全屏即可随手切上下首；
  2. 主屏左下角音质按钮直接展示当前 4 字大师模式名（如「旗舰揭纱」「静电极透」「影院全景」），并支持 **长按一键秒切原声 A/B 对比**（开启时琥珀色高亮提示，无需进入调音台即可随时盲听对比）。
- **4×4 十六大师调音台体验打磨**（[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)）：
  1. 4×4 十六宫格按行补上四大声学分区标题（`旗舰解析 / 空间声场 / 人声原声 / 模拟律动`），视觉层级一目了然；
  2. 调音台主界面新增一键展开的 **「快速微调（低音量感 / 人声距离 / 空气亮度）」** 实时三滑块，听歌时随手拉亮/加低音，不必再钻进二级专业菜单；
  3. 修正「一键推荐配置」残留开启 R128 压响度与强制 2x 升频的旧逻辑（改为晶透「旗舰揭纱」+ 全动态直出），并完善 B 站登录凭证对免费账号稳拿高码率的说明。

## 1.40（十六大师 4×4 声学矩阵 · 去重升级）

- **调音台升级为 4×4 十六大师声学矩阵**（[Convolver.java](src/cn/pulse/player/Convolver.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)）：
  1. 界面从 3×4 升级为整齐对称的 **4×4 四行四列**，统一为精炼 4 字单行按钮，按四大声学维度清晰分区：
     - **旗舰解析**：`金砖母带`、`HD800S`、`旗舰揭纱`、`静电极透`（新增 STAX 静电级轻盈低频与极速飘逸高频）
     - **空间声场**：`近场监听`、`维也纳厅`（清 200Hz 混响浑浊并提亮弦乐）、`万人现场`（提亮前排 PA 消除此前发暗）、`影院全景`（新增 IMAX 2×2 环绕 + 深潜 LFE + 清晰对白）
     - **人声原声**：`女毒清甜`、`男声磁性`（新增 128Hz 胸腔共鸣 + 265Hz 去闷）、`原声器乐`（新增零混响录音室不插电拨弦颗粒）、`深夜柔听`（新增强制 ISO 226 低音量补偿 + 暖木微空间护耳助眠）
     - **模拟律动**：`甲类胆机`（清亮偶次谐波不闷高频）、`黑胶唱机`（纯复古 14kHz 滚降与胶片暖声）、`电音炮王`、`ACG燃曲`
  2. 彻底拆解此前重叠的三套暖糊模式（`甲类胆机 / 黑胶 / 爵士酒馆`），版本升级至 `TUNING_VER = 140`，覆盖安装后自动把老用户原有 12 模式槽位平滑映射到对应新模式。

## 1.39（vivo 原子随身听 / 原子岛原生满血适配）

- **vivo OriginOS 原子随身听与原子岛原生接入**（[AndroidManifest.xml](AndroidManifest.xml)、[VivoAtomicBridge.java](src/cn/pulse/player/VivoAtomicBridge.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)、[CoverArt.java](src/cn/pulse/player/CoverArt.java)）：
  1. 将 `PlayerService` 升级为标准 `MediaBrowserService` 并声明 `com.vivo.musicwidgetmix.support.service`、`android.media.browse.MediaBrowserService`、`android.intent.action.MEDIA_BUTTON` 与 `android:appCategory="audio"`，安装后可在系统「原子随身听 → 设置 → 其他音源」中发现并勾选 G music，同步支持锁屏随身听、原子岛音乐卡片与车载/蓝牙媒体浏览；
  2. 完整写入 `vivomusicmix.media.metadata.support_event = 4095` 全能力位、HTTPS 封面地址 + 位图、`Rating.RATING_HEART` 红心双向同步、`SET_REPEAT_MODE` / `SET_SHUFFLE_MODE` 播放模式切换与平滑进度拖动；
  3. 同步下发整段带时间轴（含个人微调偏移）LRC 歌词及 vivo `lrc_change` 协议字段，并补齐「当前播放 / 我喜欢的音乐 / 本地音乐」（`vivomusicmix_*_list`）三大歌单目录与非空歌手副标题，点击任意歌曲即可直接切播。

## 1.38（晶透亮丽解析调音 · 告别白开水）

- **全耳机档位「旗舰揭纱解析」与主流大师模式亮透重调**（[Convolver.java](src/cn/pulse/player/Convolver.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[MasteringEngine.java](src/cn/pulse/player/MasteringEngine.java)）：
  1. 重调 **IE 200 / TRN 美人鱼** 1024 阶旗舰 FIR：彻底填平 IE 200 原厂 4.5–5.5kHz 偏暗凹陷（`+3.4 dB`），将 9.5–16kHz 极高频光泽抬至 `+2.8 ~ +4.8 dB`（仅窄切 `7.65kHz` 齿音峰）；TRN 美人鱼同步拉亮 3–4.5kHz 与 10.5–16.5kHz 空气感，不再发暗发平；同步提亮通用与蓝牙通透 EQ、`万元金砖重制`、`HD800S`、`女毒清甜` 与 `ACG 燃曲`；
  2. 将「瞬态揭纱」改造为**纯高频晶透起音（`>850 Hz`）**，`<850 Hz` 低频与中低频 100% 零介入绝不发闷，只让拨弦、钢琴颗粒、人声气口与镲片泛音鲜活立现；
  3. 强化非会员 B 站有损高频重建（DSEE 2.0 衔接点下探至 `9.8 kHz`、提升有损驱动），把 AAC 10–16kHz 被切暗的泛音真正补亮（无损依然自动旁路）；版本号升至 `TUNING_VER = 138`，覆盖安装后自动刷新旧版内置大师模式。

## 1.37（B 站 WBI 高码率拉流、R128 默认释放动态与纯线性旗舰参考声）

- **B 站 WBI 官方签名拉流与无会员高码率优化**（[BiliClient.java](src/cn/pulse/player/BiliClient.java)、[PlaylistImporter.java](src/cn/pulse/player/PlaylistImporter.java)、[SoundConsoleUi.java](src/cn/pulse/player/SoundConsoleUi.java)）：
  1. 接入官方 WBI 签名 `/x/player/wbi/playurl`（自动获取并缓存 `wbi_img` 密钥，兼容游客 `-101` 响应并支持旧接口回退），解决老接口非会员易被限流至 64k/132k 低码率 AAC 的问题，稳定获取免费最高档 `30280` 音轨；
  2. 优化 `SESSDATA` 引导提示（普通免费账号也能避免游客降级、稳拿 `30280` 高码率；大会员账号自动多探候选优先抢 FLAC/杜比）。
- **底层无染音质与纯线性「旗舰揭纱解析」重构**（[UsbExclusive.java](src/cn/pulse/player/UsbExclusive.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[Convolver.java](src/cn/pulse/player/Convolver.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)）：
  1. EBU R128 跨曲等响度改为**默认关闭**（保留开关可按需启用），不再默认将流行歌压低 `-5 ~ -7 dB`，彻底还原原曲满幅气势与自然动态，原声 A/B 对比响度完全一致；
  2. 移除蓝牙增强隐式强插的 `0.4ms Haas` 延迟，消除蓝牙听歌时的中高频梳状滤波染色；
  3. 重构「旗舰揭纱解析」为真正的发烧级**纯线性参考模式**（零多段 LR4 360° 相位旋转、零 4ms 瞬态泵浦、零相位涂抹、单路 1024 阶最小相位 FIR + 仅对有损流生效的 2x DSEE 空气重建），并按 IE 200 / TRN 美人鱼真实声学重调饱满自然的参考曲线（不挖空中低频厚度、不叠刺耳高频），升级后自动刷新旧版内置大师模式；
  4. `HiResPlayer` 24-bit 打包升级至 64-bit `double` 纯净 TPDF 抖动，5 阶 Lipshitz 噪形严格限定在 `<=48kHz` 16-bit。

## 1.36（UAC 音量防风暴、旗舰解析去闷去杂、零双份解码流量与息屏省电）

- **「旗舰揭纱解析」与重度 DSP 模式深度去闷、去杂调校**（[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[MasteringEngine.java](src/cn/pulse/player/MasteringEngine.java)、[Convolver.java](src/cn/pulse/player/Convolver.java)）：
  1. 重排 Stage 2 处理管线为「线性 FIR 卷积 → 轻度三段微细节 → 有损空气重建 → >340Hz 瞬态揭纱 → 空间」，彻底消除此前瞬态尖峰撞击非线性 DSEE 泛音、又被多段压缩器反压抽吸的发杂问题；
  2. 收紧多段向上压缩触发区（由凹函数改为线性仅抬升真正弱音呼吸细节，不再把中等音量伴奏与混响顶到人声平面），并放宽向下阈值至 -7.5 dBFS、收敛等响补偿上限，让 3ms 真峰值前瞻限幅器只做干净保护而不再常年深压；
  3. 精修「旗舰揭纱解析」：修复通用耳机档误回退「温润流行人声（砍高频）」的隐患（改为通透器乐 EQ）；关闭全通相位涂抹、`DSEE` 改为无损自动旁路防高频毛刺；人声微调与全息浮雕频点从偏鼻音的 1.45–1.85 kHz 迁至清澈的 2.25–2.55 kHz；重调 IE 200 / TRN 美人鱼 1024 阶旗舰 FIR（深切 160–320 Hz 浑浊、去鼻音堆叠、收窄齿音豁口），升级后自动刷新旧版内置大师预设。
- **UAC 硬件独占音量防风暴与原生驱动加固**（[jni/gmusic_uac.c](jni/gmusic_uac.c)、[UsbDacDriver.java](src/cn/pulse/player/UsbDacDriver.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)、[MainActivity.java](src/cn/pulse/player/MainActivity.java)、[FocusActivity.java](src/cn/pulse/player/FocusActivity.java)）：
  1. `UsbDacDriver` 在初始化探测静音通道模式，对未变化的 Q8 硬件音量与静音状态零重复下发 EP0 `controlTransfer`，连续 3 次 EP0 失败自动熔断回退软件音量，并改用 `rd.lock() + ctrlLock` 消除 `applyVolume` 与 `close()` 竞态；
  2. `PlayerService` 合并节流快速连按音量键（40ms 间隔），改用轻量 UI 监听刷新取代全量通知栏/MediaSession 轰炸；前台主界面与横屏专注页直接接管实体音量键并弹出轻量化 `USB 音量` 提示条；
  3. `gmusic_uac.c` 将单包微秒级淡入淡出升级为跨包 5ms 余弦包络，`nativeClose` 增加退出前 URB 排空回收循环，彻底杜绝爆音与退出时内核悬空 URB；
  4. 拔出 USB 小尾巴时即使底层写入先于 `DETACHED` 广播报错也立即暂停保护，不再触发 300ms 延迟后切外放；`usbReceiver` 在 Android 13+ 收紧为 `RECEIVER_NOT_EXPORTED`。
- **隐私安全与零双份流量/解码**（[BiliClient.java](src/cn/pulse/player/BiliClient.java)、[PcmAnalyzer.java](src/cn/pulse/player/PcmAnalyzer.java)、[PcmSignal.java](src/cn/pulse/player/PcmSignal.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)、[UsbExclusive.java](src/cn/pulse/player/UsbExclusive.java)）：
  1. 新增不含 `Cookie/SESSDATA` 的 `BiliClient.mediaHeaders()` 用于 B 站音频 CDN 播放与下载，防止账号凭证外泄；本地账号密码与 `SESSDATA` 强制走 Android Keystore 加密；
  2. `PcmAnalyzer.LiveFeed` 直接从 `HiResPlayer` 已解码音频流零分配采样，UI 渲染帧按需执行查表加速 FFT，彻底省掉开启可视化时的第二路网络下载与第二路 `MediaCodec` 解码；
  3. 复用预探测 `SourceSpec` 与已打开的 `MediaExtractor`，消除在线切歌前多余的 HTTPS 探测连接。
- **母带 DSP 健壮性、R128 响度与息屏续航优化**（[MasteringEngine.java](src/cn/pulse/player/MasteringEngine.java)、[HiFiDsp.java](src/cn/pulse/player/HiFiDsp.java)、[LoudnessEngine.java](src/cn/pulse/player/LoudnessEngine.java)、[FloatingLyrics.java](src/cn/pulse/player/FloatingLyrics.java)、[LrcLyrics.java](src/cn/pulse/player/LrcLyrics.java)、[CloudAccount.java](src/cn/pulse/player/CloudAccount.java)）：
  1. 修复 `MasteringEngine` 前瞻限幅器 `int` 计数器溢出并将 2x Half-Band 滤波器改为 2 的幂环形缓冲；修复 `HiFiDsp` 单声道音轨未同步右声道问题；统一 `HiResPlayer.configHasLimiter()` 并在运行期动态刷新 R128 限幅保护；将 `LoudnessEngine.save()` 移出音频线程；192kHz 曲尾排空动态匹配 `dsp.latencyFrames() + 128`；
  2. 桌面悬浮歌词在息屏时自动停止 180ms 定时刷新；在线歌曲完成 100% 内存预载后自动释放 `WifiLock`；
  3. 歌词在线缓存迁出 `SharedPreferences` 改为 `cacheDir/lyrics` 原子文件 LRU；更新/清除 B 站 `SESSDATA` 自动清旧音质缓存；云同步补齐歌单曲目级 LWW 删除同步并清理历史残留键；拆分 `CloudSyncUi` 与 `SoundConsoleUi` 精简 `MainActivity`。

## 0.45（外部音乐软件歌单批量导入 + 双源智能按需匹配）

- **一键批量导入外部歌单**（[PlaylistImporter.java](src/cn/pulse/player/PlaylistImporter.java)、[PlaylistImportUi.java](src/cn/pulse/player/PlaylistImportUi.java)）：
  1. **网易云音乐**：粘贴歌单分享链接（含 `163cn.tv` 短链）即可拉取完整歌单（突破公开接口仅返前几首的限制，自动分批拉取全部 `trackIds` + 精确时长 + 高清专辑封面，超 1000 首自动拆分为多个歌单）；粘贴**网易云个人主页链接**可直接列出并全选批量导入该账号全部公开歌单；
  2. **QQ 音乐 / 酷我音乐 / B站公开收藏夹**：粘贴分享链接（含短链）即可一键整单导入并同步高清封面；
  3. **万能文本 / 相册截屏提字批量导入**：适配汽水音乐、酷狗、Apple Music、Spotify 或私密歌单，支持多行 `歌名 - 歌手`、`1. 歌名 - 歌手`、`《歌名》歌手` 等格式，自动清理序号与 VIP/SQ/时长等杂行。
- **按需双源精准匹配与零限流体验**（[PlayerService.java](src/cn/pulse/player/PlayerService.java)、[CoverArt.java](src/cn/pulse/player/CoverArt.java)、[LibraryBackup.java](src/cn/pulse/player/LibraryBackup.java)、[TrackDownloads.java](src/cn/pulse/player/TrackDownloads.java)）：
  1. 导入几百首歌仅需 1–2 秒，彻底避免批量搜源触发 B站 412 限流；播放时自动在 YouTube + B站并行按精确时长匹配原版音轨并持久缓存；
  2. 连播时曲尾提前 12 秒静默预解析下一首，实现整单丝滑连播；支持歌词页内一键「切换音源版本」，并完整兼容我的喜欢、云同步、传歌暗号、双人一起听与单曲下载。

## 0.44（修复定时停止播放）

- **彻底修复「定时停止播放」弹窗无法选择与渐弱收尾爆音**（[MainActivity.java](src/cn/pulse/player/MainActivity.java)、[PlayerService.java](src/cn/pulse/player/PlayerService.java)、[HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java)）：
  1. 修复原生 `AlertDialog.Builder` 同时调用 `setMessage()` 与 `setItems()` 导致全部定时选项被系统隐藏的问题，重构为带实时倒计时、8 档常用快捷定时（含播完本首 / 5–90 分钟）与 `1–480` 分钟自定义输入的独立弹窗；
  2. 主界面新增可点击的实时倒计时胶囊条，随时一目了然查看剩余时间、修改或取消；
  3. 修复定时到期前把 `sleepGain` 提前恢复为 `1.0` 导致停播瞬间音量猛抬一下的缺陷（先静音暂停再复位增益），并减少最后 30 秒内冗余通知栏刷新频率。

## 0.43（界面精修、性能优化与安全加固）

- **竖屏主界面全面对齐横屏影院质感**（[MainActivity.java](src/cn/pulse/player/MainActivity.java)、[SlimProgressBar.java](src/cn/pulse/player/SlimProgressBar.java)、[MoreMenuSheet.java](src/cn/pulse/player/MoreMenuSheet.java)）：
  1. 新增统一线条矢量图标集（播放/暂停、上/下一首、搜索、播放列表、歌单、调音台、更多），结合已有红心/循环/随机矢量图，主界面切换为通透暗黑毛玻璃胶囊按钮与中心圆形强调播放键；
  2. 抽取通用超细可拖动 `SlimProgressBar` 供主界面与横屏模式共用，并与封面动态取色实时联动；
  3. 补齐主界面标题行左侧对称占位，解决歌名相对歌手/歌词视觉微偏左问题；
  4. 将「更多」的 14 项平铺列表升级为 4 分组双列底部面板（声音与播放 / 视觉与歌词 / 一起听与云同步 / 曲库与数据）。
- **三项底层性能瓶颈优化**：
  1. [HiResPlayer.java](src/cn/pulse/player/HiResPlayer.java) 的 8-Tap Blackman-Sinc 重采样改用 512 相位线性插值查找表（LUT），彻底消除实时音频线程上的逐采样点堆分配与高频三角函数计算；
  2. [MainActivity.java](src/cn/pulse/player/MainActivity.java) 与 [FocusActivity.java](src/cn/pulse/player/FocusActivity.java) 将 `CoverArt.makeAmbientBackdrop()` 盒式模糊移至后台单线程池并加入滑块防抖与代数取消，主线程零阻塞；
  3. [SwipeTrackRow.java](src/cn/pulse/player/SwipeTrackRow.java) 新增 `bind()` 复用接口，播放列表、我的喜欢、主题管理与歌单选歌全部真正复用 `ListView` 视图。
- **安全与原生并发加固**：
  1. [CloudAccount.java](src/cn/pulse/player/CloudAccount.java) 与 `ListenTogether.java` 留空自动生成暗号升级为 10 位高熵字母数字串（~1.1×10^15 组合），保留自定义暗号兼容并加入短纯数字弱暗号提醒；
  2. [jni/gmusic_uac.c](jni/gmusic_uac.c) 将 URB 提交状态改为 `atomic_int` 并将 `played_frames` 归零/累加统一纳入 `ring_lock`，消除 `nativeClose` 与 seek 临界竞态；
  3. [build.sh](build.sh) 自动从 `AndroidManifest.xml` 提取版本号；清理公开仓库中失效的私有备份说明文档。

## 0.42

- 影院级横屏视觉重构（居中旋转高清 CD + 72 槽放射点阵脉冲环 + 左右对称竖向点缀声波翼 + 超细进度条与顶部歌词）；
- 竖屏旋转唱片模式同步改用外圈放射点阵光环替代横穿封面的波形线。

## 0.41

- 新增桌面悬浮歌词（[FloatingLyrics.java](src/cn/pulse/player/FloatingLyrics.java)）：支持自由拖动记忆位置、锁定触摸穿透、字号/底栏透明度/5 套配色与自动隐身；
- 新增全参数实时可调歌曲封面系统（[CoverArt.java](src/cn/pulse/player/CoverArt.java)）：支持本地内嵌图、B站、YouTube 去黑边裁剪、网易云回退、氛围模糊背景、旋转唱片与封面取色。

## 0.40

- 五重根治切后台声音暂停（全链路后台防抢焦点、48kHz 20Hz 非零防冻结保活音轨、Android 12–16 前台媒体服务加固、弱网自动退避重连、暂停原因追踪）；
- 重构免 VPN 双源同步歌词（网易云双语 + LRCLIB 并行竞速、智能洗标题、手动搜词换词与每曲 ±0.5s 时间轴微调）。

## 0.39

- 解锁 B站公开 Hi-Res FLAC / 30280 与 YouTube 48kHz 高码率 Opus 音轨；
- 新增二阶心理声学噪声整形抖动、8-Tap Blackman-Sinc 重采样、11.5kHz 高频空气微调、慢速 RMS 跨曲音量均衡、45ms 暂停微淡出与主界面快捷调音入口。

## 0.38

- 并发多页拉取 50–65 条搜索结果并支持无限翻页加载与音乐优先排序；
- 重构「猜你喜欢」相似风格拓展与一键私人电台连播。

## 0.37

- 新增原生 YouTube 音频引擎（[YtClient.java](src/cn/pulse/player/YtClient.java)）与智能双源搜索；
- 新增跨网络无感自动切源（YouTube ↔ B站互为回退，开不开 VPN 都能听）。

## 0.36

- 新增双人异地实时「一起听」（端到端加密 + UTC 墙钟延迟补偿 + 心动气泡）；
- 新增端到端加密云账号 LWW-CRDT 双向同步、传歌暗号、蓝牙耳机智能音质增强与同步滚动歌词。

## 0.34 – 0.30

- 0.34：补齐 `PARTIAL_WAKE_LOCK` / `WifiLock`、UAC URB 巡检重提与 1.5s 环形缓冲，新增 TRN 美人鱼适配；
- 0.33：64-bit 双精度 PEQ（森海 IE 200 曲线）、M/S 全景 3D 声场与助眠渐弱定时；
- 0.32：自研 `libgmusic_uac.so` UAC 1.0/2.0 原生 USB 硬件独占驱动；
- 0.31：Hi-Res 32bit 浮点音频引擎、FLAC/WAV 位深探测、TPDF 抖动与 6ms 余弦防爆音；
- 0.30：Android 14+ `AudioMixerAttributes` USB 独占模式。

## 0.29 – 0.15

- 0.29 / 0.28：统一喜欢查重歌名清洗与序号识别规则；
- 0.27：独立歌单与猜你喜欢；
- 0.26 / 0.25：横竖屏音频分析交接优化与实时视觉调节滑块；
- 0.24 – 0.21：音频分析连续性修复与可视化动态比例微调；
- 0.19 – 0.15：静态 JSON 主题系统、队列长按边缘自动滚动排序与架构精简（彻底移除 WebView/动态脚本）。
