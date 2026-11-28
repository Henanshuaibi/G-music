# G music 更新日志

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
