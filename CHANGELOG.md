# G music 更新日志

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
  1. [CloudAccount.java](src/cn/pulse/player/CloudAccount.java) 与 [ListenTogether.java](src/cn/pulse/player/ListenTogether.java) 留空自动生成暗号升级为 10 位高熵字母数字串（~1.1×10^15 组合），保留自定义暗号兼容并加入短纯数字弱暗号提醒；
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
