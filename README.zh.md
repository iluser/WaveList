<p align="center">
  <img src="assets/logo.svg" width="112" height="112" alt="WaveList 标志">
</p>

# WaveList

[Bahasa Indonesia](README.md) · [English](README.en.md) · [中文](README.zh.md)

<p align="center">
  <a href="https://github.com/iluser/WaveList/releases/latest"><img src="https://img.shields.io/badge/%E4%B8%8B%E8%BD%BD_Android_%E7%89%88-APK-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="下载 Android 版"></a>
  <a href="https://github.com/iluser/WaveList/releases?q=desktop&expanded=true"><img src="https://img.shields.io/badge/%E4%B8%8B%E8%BD%BD_Windows%2FLinux_%E7%89%88-Desktop-0078D4?style=for-the-badge&logo=windows&logoColor=white" alt="下载 Windows/Linux 版"></a>
</p>

**选哪个文件？** Android：大多数手机选以 `-arm64.apk` 结尾的文件（约 6 MB），
`-armeabi-v7a.apk` 仅适用于旧款 32 位手机。Windows：选 `.exe` 文件。Linux：
Debian/Ubuntu 选 `.deb`，其他发行版选 AppImage。桌面安装包也很小，只有几 MB。

**听音乐，不折腾——免费、无广告、无需账号。** WaveList 是适用于 Android、
Windows 和 Linux 的轻量音乐播放器：搜索歌曲、立即播放、创建歌单、下载歌曲
以便无网络聆听、跟随随歌曲滚动的歌词，还能导入 Spotify 或 YouTube 的公开
歌单。你的歌单和历史记录保存在你自己的设备上。它体积小，在旧手机上也流畅
（Android 7.0 及以上）。

WaveList 是独立的非官方应用，与 YouTube、YouTube Music、Spotify 或 Google
无关。最新版本始终在 [Releases 页面](https://github.com/iluser/WaveList/releases)
（本次发布：Android 0.10.0、桌面版 0.4.0）。

## 安装方法

### Android

1. 点击上方的**下载 Android 版**按钮，下载以 `-arm64.apk` 结尾的文件
   （旧款 32 位手机选 `-armeabi-v7a.apk`）。
2. 打开下载好的文件，点击**安装**。如果手机询问是否允许从浏览器或文件
   管理器安装，请为该应用允许。
3. 如果出现 **Play Protect** 警告，点击**仍然安装**（Install anyway）。
   对于从 Play 商店之外安装的应用，这个警告很正常——Google 尚未审核
   WaveList。关键是：只安装来自本官方页面的文件。如果文件来自其他地方，
   请不要继续。

### Windows

1. 点击上方的**下载 Windows/Linux 版**按钮，下载 Windows 的 `.exe` 文件。
2. 打开该文件。如果出现蓝色的 **SmartScreen** 界面（"Windows protected
   your PC"），点击 **More info** → **Run anyway**。这个警告是因为
   WaveList 安装包尚未使用付费数字签名，并非检测到病毒。即便如此，也请
   只从本官方页面下载。

### Linux

- **Debian/Ubuntu：** 下载 `.deb` 文件，用软件包安装器打开，或运行
  `sudo apt install ./WaveList-Desktop-*.deb`。
- **其他发行版：** 下载 `.AppImage` 文件，设为可执行
  （`chmod +x WaveList-Desktop-*.AppImage`），然后打开它。

## 常见问题

**WaveList 安全吗？**
请只从上方官方 Releases 页面下载。WaveList 免费、无广告、无需账号，也不
收集分析或追踪数据；Android 应用内更新在安装前会先验证。Play Protect /
SmartScreen 警告是因为 WaveList 从官方应用商店之外安装，且安装包尚未使用
付费数字签名。没有任何应用能诚实地保证 100% 安全，所以请保持谨慎，不要
安装来自其他来源的 WaveList 文件。

**为什么不在 Play 商店上架？**
WaveList 是第三方音乐服务的非官方客户端，Play 商店政策不允许这类应用。
因此 WaveList 直接通过 Releases 页面分发。

**能在 iPhone 上用吗？**
还不能。WaveList 支持 Android、Windows 和 Linux。

**APK 装不上，为什么？**
几乎总是选错了文件：大多数手机用 `-arm64.apk`；`-armeabi-v7a.apk` 仅适用于
旧款 32 位手机。也请确认手机是 Android 7.0 或更新版本。如果下载中途中断，
删除文件重新下载；如有提示，允许从浏览器/文件管理器安装。

**歌曲放不出来，怎么办？**
检查网络连接，然后试试其他歌曲——有时某首歌被音乐服务限制。如果所有歌曲
都失败，把 WaveList 更新到最新版本。已下载的歌曲无网络也能播放。

**换手机，歌单会丢吗？**
不会。在旧手机打开设置 → 导出备份，再在新手机（或 WaveList 桌面版）导入
该备份文件。歌单、喜欢的歌曲和历史记录都会迁移；下载文件不会，但可以从
歌单重新下载。

**我的数据会去哪里？**
歌单、历史记录、下载和设置保存在你的设备上。为了正常工作，应用会把搜索词
和歌曲请求发送到 YouTube Music，把歌曲名和艺人名发送到 LRCLIB 以查找歌词，
在你点击“翻译”时把歌词行发送到翻译服务，并向 GitHub 检查更新。

**如何更新？**
Android：有新版本时 WaveList 会提示，并可在应用内下载；也可以从 Releases
下载最新 APK 覆盖安装——数据不会丢失。桌面版：在设置 → 更新中检查，或下载
最新安装包覆盖安装。最新版本始终在 Releases 页面。

**发现问题？**
在 [Issues](https://github.com/iluser/WaveList/issues) 报告——请写明你的设备、
WaveList 版本，以及复现问题的步骤。

## 面向开发者

所有技术内容——详细功能、架构、项目结构、构建方法和设计决策——都在下方。

[功能](#功能) · [架构](#架构) · [项目结构](#项目结构) ·
[核心 API](#核心-api) · [播放原理](#播放原理) ·
[桌面版 Linux 与 Windows](#桌面版-linux-与-windows) ·
[从源码构建（Android）](#从源码构建android) · [开发](#开发) ·
[设计决策](#设计决策与经验教训) · [路线图](#路线图) ·
[免责声明](#免责声明) · [许可证](#许可证)

## 功能

**播放**

- 搜索歌曲，带防抖自动搜索；点按结果即可立即播放。
- 通过 Media3 `MediaLibraryService` 实现后台播放、媒体通知、锁屏控制，
  以及耳机/蓝牙支持。
- 进度拖动、上一首/下一首、随机与循环（关 / 全部 / 单曲）。完整播放器
  是一个不透明的全屏面板（封面色渐变、拖动手柄、下拉箭头 / 下滑 / 返回键
  回到你来时的标签页）——标签栏绝不会半遮半掩地留在它后面。真正的
  **停止**（区别于暂停）位于播放器内、迷你播放器的 ✕，以及媒体通知的
  停止按钮：停止会结束播放、清空队列、关闭通知与迷你播放器，并取消睡眠
  定时器，而下载会在自己的服务中继续运行。
- **无缝播放 + 可选交叉淡化**（`0.7.1-lyrics-xfade`）：队列/专辑顺序播放
  时切歌无停顿（下一首会预取到播放器窗口，且显式关闭
  `pauseAtEndOfMediaItems`）。设置中新增**交叉淡化滑杆，0–12 秒，默认
  0**（0 = 原来的无缝行为，不变）。大于 0 时，第二个无会话的 ExoPlayer
  播放下一首的开头，同时等功率音量斜坡让两者重叠；主播放器——仍掌管
  MediaSession、通知、小组件、Android Auto 与 EQ 音频会话——随后前进到
  下一首的同一位置，第二个播放器停止。它适用于相关歌曲电台、随机、
  全部循环、下载与 Android Auto 队列，任何失败（第二个播放器缓冲/出错、
  用户跳过/暂停/拖动、睡眠定时器、停止）都会取消重叠并恢复音量——主播放
  从不依赖它。单曲循环与睡眠定时器激活时会跳过交叉淡化。设置中如实说明
  的限制：重叠的几秒内，即将切入的歌曲尚未经过均衡器/低音增强（音频会话
  不同）；交接完成后 EQ 恢复完整生效。
- 预取下一首让切歌感觉即时，播放缓冲针对不稳定网络调校。流以有界的
  512 KB Range 分块获取（见下文限速教训），播放出错会依次通过其余
  InnerTube 客户端重试；若缓冲显示网络撑不起所选音质，音质会自动下调
  （并在屏幕上说明），待缓冲恢复健康后，后续歌曲再恢复。
**队列与相关歌曲**

- 每种播放上下文（搜索结果、歌单、我喜欢的歌曲）之后都跟着自动生成的
  **相关歌曲**尾巴——主流流媒体应用风格的无尽电台。
- 播放器显示完整的**接下来播放**队列；点按任意条目即可跳转。
- 队列快空时，它会从最后一首歌自动补充并去重，播放不会就此停下。

**歌单**

- 创建、重命名、删除歌单；从搜索结果或播放器添加歌曲；移除歌曲；防止
  重复。
- 内置**我喜欢的歌曲**歌单，通过爱心按钮填充。
- 按顺序或随机播放歌单。歌单以 JSON 本地存储，原子写入并带备份副本——
  无账号、无服务器，文件损坏也不会让应用崩溃。

**歌单导入、备份与收听统计**（`0.7.0-import`）

- **导入公开歌单**：粘贴 Spotify（`open.spotify.com/playlist/…`）或
  YouTube / YouTube Music（`…/playlist?list=…`）链接。YouTube 歌曲保留
  原始视频 ID（InnerTube `browse` 带 continuation，最多 200 首）。Spotify
  无需 API 密钥或账号：标题/艺人/时长来自公开嵌入页，然后每首歌在 Rust
  核心中以标题 + 艺人 + 时长评分与 YouTube Music 搜索匹配（卡拉 OK/
  翻唱/live/remix 候选会被扣分，除非确实需要）。匹配逐首进行并带礼貌的
  延迟，显示每首的进度与匹配/失败结果，且只在你确认歌单名称后才保存——
  部分失败绝不会拖垮整个导入，未匹配的歌曲会被报告，绝不悄悄替换。
  界面如实说明的限制：Spotify 公开嵌入页只暴露前 100 首，WaveList 最多
  导入 200 首。私人歌单与自动生成的 Mix/电台链接无法导入。
- **备份导出/导入**：一个 JSON 文件包含歌单（含我喜欢的歌曲）、收听历史
  与重要设置（流/下载音质、歌词保持亮屏、交叉淡化、均衡器），通过系统
  文件选择器（SAF）或分享面板操作。导入会**合并**且不产生重复（同名
  歌单合并歌曲，历史按歌曲合并），并应用备份中的设置。下载的音频故意
  不包含在内——它体积大，且可从恢复的歌单重新下载；界面会说明这一点。
- **收听统计**来自本地播放历史：估计总分钟数（歌曲时长 × 播放次数）、
  最近一周 / 一月 / 全部时间的热门歌曲与艺人、带 24 小时柱状图的最爱
  收听时段，以及可分享的统计卡片图片。自此版本起记录每次播放的时间戳；
  旧历史只有总数 + 最后播放时间，因此早期的周/月与最爱时段数字是估计
  值——界面会说明。统计只涵盖 WaveList 在这台手机上记录的内容（最多
  200 条历史），绝不包含你在其他服务上的历史。

**本地音乐库——手机上的音乐文件**（`0.7.2-local-cast`）

- **本地**标签页通过 MediaStore 列出手机上已有的音乐（标题/艺人/专辑/
  时长、专辑封面、搜索，以及按标题/艺人/专辑/最新/时长排序；含全部播放
  与随机）。权限范围很窄：API 33+ 用 `READ_MEDIA_AUDIO`，旧手机用旧版
  `READ_EXTERNAL_STORAGE`（上限 API 32）。没有权限时，该标签页会解释为何
  需要并提供请求按钮（永久拒绝后则提供跳转系统设置的捷径）——无论如何
  选择，所有在线功能都照常工作，且不会上传任何内容。
- 本地歌曲是一等队列成员：从其 MediaStore 内容 URI 播放（无需解析、不耗
  流量、离线可用），与在线歌曲自由混排在歌单、我喜欢的歌曲、队列、历史
  与收听统计中，并在授予权限时出现在 Android Auto 浏览中。内部而言，
  本地歌曲 ID 是 `local:<MediaStore id>`，因此已有的歌单/历史/备份文件
  无需更改格式。仅在线的路径（流解析、相关歌曲电台、推荐、下载）会显式
  跳过本地歌曲；混合歌单只下载其中的在线歌曲，界面会说明跳过了多少首
  本地歌曲。本地歌曲的歌词按文件标题/艺人/时长通过 LRCLIB 匹配（有则
  同步；绝不用编造的 ID 查询 InnerTube）。
- 如实的限制：本地条目引用的是*这台*手机上的 MediaStore ID——在另一台
  手机上恢复备份会保留条目，但文件可能不存在。文件缺失/被移动（或音频
  权限被撤销）会以清晰消息失败，队列跳到下一首（有界，全坏队列不会无限
  循环），而不是默默卡住。铃声/通知/录音会被 MediaStore 的 `IS_MUSIC`
  标志过滤掉。

**离线下载**

- 从搜索结果、歌单或播放器下载任意歌曲，或一次性下载整个歌单。下载在
  **前台服务**中逐首运行，带进度通知（百分比、速度、ETA、取消），因此
  关闭界面也能继续，并能扛过 Doze/OEM 省电杀手。队列——包括带通俗易懂
  失败原因与一键重试的失败项——在应用重启后依然保留；失败的下载绝不会
  被悄悄丢弃。网络中断会自动退避重试，并通过 HTTP Range **从 `.part`
  文件续传**，而不是从零开始，这在慢速/不稳定连接上很重要。每首歌以
  **4 个并行分段**、有界 512 KB Range 分块下载——googlevideo 会把单个
  长请求限速到大致播放节奏（实测：3.5 MB 歌曲 35 KB/s，分段则
  5.3 MB/s）——带每分段续传状态、极慢网络下自适应连接数，且播放始终
  优先于下载带宽。独立的**下载音质**设置（跟随流 / 高 / 省流 / 超省流）
  以文件大小换下载时间。进度环与进度条显示真实字节百分比，速度与 ETA
  经过平滑。
- 下载的歌曲从本地文件播放——无需解析、不耗流量，飞行模式下也能继续
  播放。专用的**下载**标签页列出它们，含总大小、全部播放/随机与删除
  （单个或全部）。
- 文件先写入 `.part` 文件，在可用时对照 `Content-Length` 验证，然后才
  重命名到位，因此半成品下载绝不会被误认为完整。下载中途的 HTTP 403 会
  通过备用 InnerTube 客户端重试一次，与播放完全一致。下载元数据是持久
  JSON，原子写入并带备份副本，与歌单相同。
- 注意：下载保留源格式（通常为 WebM/Opus）。WaveList 可原生播放；某些
  外部播放器可能不行。

**智能缓存**

- 搜索结果与相关歌曲列表以小 JSON 缓存在磁盘上（条目数有界，1 天 /
  7 天过期）。重复搜索从缓存即时呈现并在后台刷新；离线时缓存结果仍会
  显示。这只是元数据——音频仅通过显式下载缓存。
- 封面使用显式 Coil 缓存：内存占堆的 25%，磁盘 64 MB，按确切显示尺寸。

**歌词**

- 沉浸式全屏歌词（Spotify/Apple Music 风格）：由封面主色衍生的渐变背景、
  大字排版且当前行居中、邻行按距离淡出、平滑自动滚动且在你手动滚动时
  让步（带“回到当前行”胶囊）、点行跳转、长器乐前奏时的呼吸圆点，以及
  固定在底部的完整播放控制。同步粒度为行（数据源没有逐词时间戳）；当前
  行上有一道细微扫过效果，跟随该行时长。同步歌词来自公开的
  [LRCLIB](https://lrclib.net) API，按标题/艺人/时长匹配；YouTube Music
  的纯文本歌词（匿名 InnerTube）为备用，其次是 LRCLIB 纯文本歌词。歌词
  绝不编造——不可用就是如实的“不可用”状态。
- 歌词打开时保持亮屏（默认开，可在歌词页眉或设置中切换）：仅歌词界面
  忽略手机的息屏超时，标签页或播放器绝不如此。
- **歌词翻译 + 罗马化**（`0.7.1-lyrics-xfade`）：歌词页眉中的开关。翻译
  为印度尼西亚语走免费免密钥路径——MyMemory（`autodetect|id`，保留换行，
  已在构建服务器上用英文/韩文/日文行实测）以公开 Google Translate 端点
  为备用——以与行对齐的小块请求并显示进度，然后**按歌曲永久缓存**
  （对照源行哈希验证），因此一首歌只翻译一次，之后离线可用。界面如实
  说明的限制：匿名 MyMemory 每 IP 配额有限，失败或部分结果会显示如实
  消息并可点按重试，同时原文歌词继续显示；已是印度尼西亚语的歌词会被
  指出。罗马化完全本地（无网络、无库）：谚文音节分解、假名（平文式，
  含拗音/促音/长音）、西里尔字母，以及阿拉伯字母（辅音骨架——短元音
  通常不写，因此是近似）。汉字故意**不**罗马化：正确的拼音需要庞大的
  逐字字典，因此汉字行保持原样，界面会说明。罗马化/翻译以较小行显示在
  每行原文下方，并跟随当前行强调。
- 歌词按歌曲缓存在磁盘（有界，LRU）。下载的歌曲还会得到与音频并行获取
  的**永久逐歌歌词文件**（旧下载在在线时回填），因此下载的歌曲离线也
  总有歌词；删除下载即删除其歌词。歌词失败绝不打断播放或音频下载。
- 全应用的动效遵循 Apple Music 惯例：标签页间的弹簧过渡、歌单列表/详情、
  迷你播放器 → 播放器（共享元素封面）、播放器 → 沉浸歌词、播放/暂停与
  喜欢按钮动画、封面交叉淡化、跟随封面色的播放器背景，以及列表逐项入场
  ——仅 UI 层，无逐帧列表重组。

**主页与历史**

- **主页**标签页含问候语、**最近播放**、**播放最多**（带播放次数）、以
  上次播放/喜欢的歌曲为种子的个人**推荐**、你的歌单与下载摘要。首次
  运行的空状态会指向带示例查询的搜索，而不是空白屏。
- 收听历史是持久本地 JSON（原子写入 + 备份，最多 200 条，连续重复合并），
  可从主页清除。只记录真正开始播放的歌曲。

**小组件、睡眠定时器、均衡器、Android Auto、省流**

- 可调整大小的**桌面小组件**（封面、标题/艺人、上一首/播放-暂停/下一首；
  点按打开应用）。它跟随服务的播放状态，在尚未播放任何内容时显示标志与
  “点按播放”提示。
- 播放器与设置中的**睡眠定时器**：5/10/15/30/45/60 分钟或当前歌曲结束，
  带实时倒计时与暂停前的短暂音量淡出。由服务执行，因此关闭界面也能
  继续工作。
- 播放器音频会话上的**均衡器**：设备预设、逐频段手动滑杆与低音增强。
  设置持久保存并在服务启动时重新应用；没有均衡器的设备会得到如实消息，
  而不是损坏的界面。
- **Android Auto**：WaveList 声明自己为媒体应用，并通过
  `MediaLibraryService` 暴露浏览树（最近播放 / 我喜欢的歌曲 / 歌单 /
  下载 / 授予音频权限时的本地音乐库）。选择一首歌会解析它（有本地下载
  时用本地）加上同列表的接下来几首，因此车内下一首可用。语音搜索尚未
  实现。
- 设置中的**省流音质**：高（最佳格式，~160 kbps）、省流（~70 kbps）或
  超省流（~48 kbps）。Rust 核心挑选最接近目标的直链音频格式；该选择
  适用于下一次解析与新下载，绝不适用于已有下载文件。
- **应用内更新**：WaveList 检查本仓库的官方 GitHub Releases（自动最多
  每 6 小时一次，带 ETag 缓存，另有设置中的手动检查）。新版本会在主页
  显示一张安静的卡片（带*稍后*推迟与*跳过此版本*），并在设置齿轮上显示
  圆点——绝不发系统通知骚扰。与设备 ABI 匹配的 APK 在应用内下载，带进度
  与续传，对照发布大小 + SHA-256 摘要、包名与已安装应用的签名证书验证，
  然后打开系统安装器（Android 仍会请用户确认；Android 8+ 上一次性的
  “从此应用安装”权限会在上下文中请求）。

**界面**

- 深色 Material 3 界面（Jetpack Compose），底部导航
  （**主页 | 搜索 | 歌单 | 本地 | 下载**），迷你播放器，带封面、进度、
  队列、沉浸歌词、随机/循环、喜欢、添加到歌单与睡眠定时器的完整播放器
  界面，以及**设置**界面（流音质、均衡器、睡眠定时器）。
- 缩略图按其确切显示尺寸请求，以节省带宽与内存。

## 架构

WaveList 故意拆分为**精简 Kotlin 外壳**与 **Rust 核心**，通过
[UniFFI](https://mozilla.github.io/uniffi-rs/) 连接：

```mermaid
flowchart LR
    subgraph Android["Android 应用 (Kotlin)"]
        UI["Compose 界面<br/>主页 · 搜索 · 歌单 · 下载 · 播放器 · 歌词"]
        MC["MediaController"]
        SVC["PlaybackService<br/>MediaSessionService + ExoPlayer"]
        STORE["歌单/下载/历史存储<br/>本地 JSON + 音频文件"]
        UI --> MC --> SVC
        UI --> STORE
    end

    subgraph Core["Rust 核心 (wavelist-core)"]
        SEARCH["search_songs"]
        RELATED["related_songs"]
        RESOLVE["resolve_stream<br/>+ 缓存 + 客户端备用"]
        LYRICS["lyrics<br/>LRCLIB 同步 · InnerTube 纯文本"]
    end

    UI -- "UniFFI (JNA)" --> SEARCH
    UI -- "UniFFI (JNA)" --> RELATED
    UI -- "UniFFI (JNA)" --> RESOLVE
    UI -- "UniFFI (JNA)" --> LYRICS
    SEARCH --> YTM["YouTube Music<br/>InnerTube API（匿名）"]
    RELATED --> YTM
    RESOLVE --> YTM
    LYRICS --> YTM
    LYRICS --> LRCLIB["LRCLIB API<br/>同步歌词"]
    SVC --> CDN["音频流 CDN"]
```

**为何这样拆分？**

- 音乐播放器的瓶颈是网络延迟、缓冲与封面——不是 UI 代码。
  Kotlin/Compose/Media3 是 Android 播放的成熟路径（通知、锁屏、音频焦点、
  蓝牙），因此外壳保持精简且地道。
- 所有与网络对话并解析响应的工作都在 Rust：会话处理、缓存、重试与客户端
  备用集中一处，内存安全且热路径无 GC 停顿。
- UniFFI 从 Rust API 生成 Kotlin 绑定，因此边界两侧都有类型。

## 项目结构

```
.
├── app/                        Android 应用模块
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/ilwanlabs/wavelist/
│       │   ├── MainActivity.kt     界面（主页/搜索/歌单/下载/
│       │   │                       播放器/歌词/设置），队列逻辑
│       │   ├── PlaybackService.kt  MediaLibraryService：ExoPlayer、Android
│       │   │                       Auto 浏览、EQ、睡眠定时器、小组件
│       │   ├── AppSettings.kt      流音质 + EQ 设置，睡眠状态
│       │   ├── WaveListWidget.kt   桌面小组件（RemoteViews）
│       │   ├── PlaylistStore.kt    持久本地歌单（JSON）
│       │   ├── HistoryStore.kt     持久收听历史（JSON）
│       │   ├── LyricsCache.kt      磁盘歌词缓存（JSON，LRU）
│       │   ├── LyricsTranslate.kt  歌词翻译（MyMemory/Google，
│       │   │                       逐歌永久缓存）+ 本地罗马化
│       │   │                       （谚文/假名/西里尔/阿拉伯）
│       │   ├── DownloadStore.kt    离线下载、续传、持久队列
│       │   ├── DownloadService.kt  下载引擎 + 前台服务
│       │   ├── MetadataCache.kt    有界搜索/相关元数据缓存
│       │   ├── PlaylistImport.kt   Spotify/YouTube 歌单导入界面
│       │   ├── BackupManager.kt    JSON 备份导出/导入（合并）
│       │   ├── StatsScreen.kt      收听统计 + 分享卡片
│       │   └── core/               UniFFI 生成的 Kotlin 绑定
│       │                           （构建时生成，不入 Git）
│       ├── res/                    小组件布局/drawable、Android Auto
│       │                           声明、自适应图标
│       ├── baselineProfiles/       手写 Baseline Profile 规则
│       └── jniLibs/arm64-v8a/      libwavelist_core.so
│                                   （构建时生成，不入 Git）
├── core/                       Rust crate `wavelist-core`
│   ├── Cargo.toml
│   ├── uniffi.toml             Kotlin 绑定包名
│   └── src/
│       ├── lib.rs              InnerTube 客户端、缓存、UniFFI 导出
│       └── bin/
│           ├── probe.rs        实时冒烟测试（搜索 → 流 → 导入）
│           └── uniffi-bindgen.rs
├── assets/logo.svg             标志（与自适应图标几何相同）
├── gradle/libs.versions.toml   固定依赖版本
└── scripts/
    ├── build-rust.sh           测试 → bindgen → 交叉编译 .so
    ├── build.sh                完整构建：Rust + assembleDebug
    └── build-release.sh        调试版 + 签名发布版（R8）
```

## 核心 API

Rust 核心通过 UniFFI 导出一个小型阻塞 API。**所有调用都会阻塞**，必须从
IO 调度器/线程发起。

| 函数 | 说明 |
| --- | --- |
| `searchSongs(query)` | 搜索 YouTube Music（匿名会话）。返回最多约 20 首歌。 |
| `relatedSongs(videoId)` | 一首歌的相关/电台歌曲（automix 面板，去重，最多 50）。 |
| `lyrics(videoId, title, artist, durationSeconds)` | 来自 LRCLIB 的同步歌词（按标题/艺人/时长匹配），否则 YouTube Music 纯文本歌词，否则 LRCLIB 纯文本。不可用时报错。 |
| `resolveStream(videoId)` | 解析最佳直链音频流 URL。在内存中缓存至临近过期。 |
| `resolveStreamExcluding(videoId, client)` | 与 `resolveStream` 相同，但跳过一个 InnerTube 客户端——用于播放器 HTTP 403 后重试。 |
| `resolveStreamQuality(videoId, quality)` | 与 `resolveStream` 相同，但挑选最接近音质目标的格式（`HIGH` 最佳，`SAVER` ~70 kbps，`ULTRA_SAVER` ~48 kbps）。按音质缓存。 |
| `resolveStreamExcludingQuality(videoId, client, quality)` | `resolveStreamExcluding` 的音质感知变体。 |
| `invalidateStream(videoId)` | 丢弃缓存的流 URL，让坏 URL 永不复用。 |
| `fetchPlaylist(link)` | 获取公开 Spotify / YouTube / YouTube Music 歌单（最多 200 首）。YouTube 歌曲带原始 `videoId`；Spotify 歌曲必须通过搜索匹配。 |
| `matchImportedTrack(title, artist, durationSeconds, candidates)` | 按标题/艺人/时长评分选出的导入歌曲最佳搜索候选，无自信匹配时为 `null`。 |
| `coreVersion()` | Rust crate 版本。 |

跨越边界的类型：

```kotlin
data class Song(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationSeconds: UInt,
    val thumbnailUrl: String?,
)

data class StreamInfo(
    val url: String,
    val itag: Int,
    val mimeType: String,
    val bitrate: Long,
    val expiresInSeconds: Long?,
    val clientName: String,   // 产生此 URL 的 InnerTube 客户端
    val userAgent: String,    // 播放器必须发送的 User-Agent
)
```

```kotlin
enum class AudioQuality { HIGH, SAVER, ULTRA_SAVER }

data class LyricLine(val startMs: Long, val text: String) // 纯文本时 startMs = -1
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean, val source: String)
```

错误以带类型的 `CoreException` 返回（`Network`、`Http`、`Parse`、
`Rejected` 等），让界面显示精确消息而非笼统失败。

## 播放原理

1. **搜索**对 InnerTube `search` 端点带歌曲过滤器运行。响应还会建立匿名
   会话（`visitorData`），后续请求复用它——没有它，播放器端点在某些网络
   上会回答 `LOGIN_REQUIRED`。
2. **相关歌曲**来自 InnerTube `next` 端点，使用 automix 歌单
   `RDAMVM<videoId>`。队列面板解析为 `Song`；种子歌曲与重复项被移除。
3. **流解析**只向 InnerTube `player` 端点请求直链音频格式（不解签名、
   不绕 DRM）。客户端依次尝试——先 `VISIONOS`，再 `ANDROID_VR`，再
   `IOS`——原因见下文。所选 URL、其客户端名与所需 User-Agent 交给
   ExoPlayer。
4. **失败恢复：** 若 ExoPlayer 报告 HTTP 错误（通常 403），界面显示确切
   状态码与客户端，作废缓存 URL，排除该客户端重新解析，并从上次位置
   继续。
5. **歌词**逐歌获取并缓存到磁盘。匿名 InnerTube 只暴露*纯文本*歌词
   （next → 歌词标签 → browse，源自 Musixmatch——已实验验证），因此同步
   行来自 LRCLIB 公开 API 并做时长感知匹配；InnerTube 纯文本为备用。
6. **流音质**（省流）在核心中选择：`HIGH` 取最高码率直链格式；
   `SAVER`/`ULTRA_SAVER` 取目标 +25%（~70/~48 kbps）及以下的最大格式，
   或当客户端只提供大格式时取最小可用格式。URL 按音质缓存，切换模式
   绝不会提供错误的版本。
7. **队列管理**位于 UI 层：上一首/当前/下一首媒体项窗口在播放器中实体化
   并随切歌扩展，而完整逻辑队列（上下文 + 相关尾巴）作为数据保留。
   下一首被预取，再下一首延迟预热缓存，以免预取饿死正在播放的歌曲。

## 桌面版 Linux 与 Windows

WaveList 桌面版是 `desktop/` 中的 [Tauri v2](https://v2.tauri.app) 伴侣
应用，把 WaveList 的核心体验——搜索、带无尽相关歌曲队列的流式播放、
本地歌单与我喜欢的歌曲、同步歌词，依然无需账号——带到 Linux 与 Windows。
界面运行在系统 webview 中（Linux 上 WebKitGTK，Windows 上 WebView2），
网络位于 Rust 后端，因此安装包相比 Electron 风格应用保持小巧。自 `v0.2.1`
起，桌面版还拥有全天稳定的每日 Mix（以喜欢的歌曲 + 常听 + 历史为种子，
每首歌附带理由）、可分享的 1080×1350 Wrapped 回顾卡（下载 PNG / 复制到
剪贴板）、5/10/20 秒淡出的睡眠定时器、分享发布链接按钮，以及流畅的
Apple 风格动画/过渡（视图过渡、封面共享元素进入歌词屏、列表错峰入场、
骨架屏微光），并遵循 `prefers-reduced-motion`，窗口失焦/最小化时暂停。

**抗限速流代理。** 如 Android 上实测（见*设计决策*），googlevideo 会把
长的普通 GET 下载限速到约 35 KB/s，太慢而无法流畅播放。因此桌面后端
通过 `127.0.0.1` 上的本地代理向 webview 提供音频，该代理以分段 Range
从上游获取流，与 Android 播放器所用技巧相同——webview 绝不直接与
googlevideo 对话。

### 下载

桌面构建发布在 [Releases 页面](https://github.com/iluser/WaveList/releases)，
使用 `desktop-vX.Y.Z` 标签，与 Android 的 `vX.Y.Z` 标签分开：

| 平台 | 文件 |
| --- | --- |
| Linux（便携） | `WaveList-Desktop-<version>-linux-x64.AppImage` |
| Linux（Debian/Ubuntu） | `WaveList-Desktop-<version>-linux-x64.deb` |
| Windows | `WaveList-Desktop-<version>-windows-x64-setup.exe` |

构建**未签名**，因此首次运行会有警告：

- **Windows：** SmartScreen 可能说 “Windows protected your PC”。点击
  *More info* → *Run anyway*。
- **Linux AppImage：** 先设为可执行，再运行：

  ```bash
  chmod +x WaveList-Desktop-<version>-linux-x64.AppImage
  ./WaveList-Desktop-<version>-linux-x64.AppImage
  ```

- **Linux .deb：** `sudo apt install ./WaveList-Desktop-<version>-linux-x64.deb`

桌面更新可在应用内设置 → 更新中检查，也可手动：下载较新的 `desktop-v*`
发布并覆盖安装。Android 应用
内更新器不受桌面发布影响——它读取发布列表，挑选带匹配 APK 的最高
Android `vX.Y.Z` 发布，完全忽略 `desktop-v*` 标签。

### 从源码构建

前置要求：Node.js 22 与 Rust（stable）。Linux 上还要安装 Tauri 系统依赖：

```bash
sudo apt install libwebkit2gtk-4.1-dev libappindicator3-dev \
  librsvg2-dev patchelf libgtk-3-dev libsoup-3.0-dev \
  build-essential libssl-dev file wget
```

Windows 上安装 Visual Studio C++ Build Tools；WebView2 随 Windows 10/11
附带（缺失时安装器会引导安装）。然后在任一平台：

```bash
cd desktop
npm ci
npx "@tauri-apps/cli@^2" build
# 安装包：desktop/src-tauri/target/release/bundle/
#   appimage/*.AppImage, deb/*.deb        (Linux)
#   nsis/*-setup.exe                      (Windows)
```

发布构建在 GitHub Actions 中运行（`.github/workflows/desktop.yml`）：
推送 `desktop-v*` 标签会构建 Linux（ubuntu-22.04）与 Windows 安装包并
附加到该标签的 GitHub Release；该 workflow 也可手动运行
（`workflow_dispatch`），以运行工件形式获取测试安装包。

## 从源码构建（Android）

### 前置要求

| 组件 | 使用版本 |
| --- | --- |
| JDK | 21（目标字节码 17） |
| Rust | stable，目标 `aarch64-linux-android` |
| cargo-ndk | 4.1.2 |
| Android SDK | platform 35，build-tools 35.0.0 |
| Android NDK | 27.2.12479018 (r27c) |
| Gradle | 8.9（wrapper） |
| Android Gradle Plugin | 8.7.3 |
| Kotlin / Compose 编译器 | 2.0.21 |
| Compose BOM | 2024.12.01 |
| Media3 | 1.5.1 |
| UniFFI | 0.28.3 |

版本固定在 `gradle/libs.versions.toml` 与 `core/Cargo.toml` 中。这套组合
故意选为与 `compileSdk 35` 互相兼容的最新组合；请整套升级，不要零敲碎打。

### 构建

```bash
git clone https://github.com/iluser/WaveList.git
cd WaveList
./scripts/build.sh
# APK：app/build/outputs/apk/debug/app-debug.apk
```

`scripts/build.sh` 运行完整流水线：Rust 单元测试 → 主机构建 → UniFFI
Kotlin 绑定生成 → `cargo-ndk` 为 `arm64-v8a` 交叉编译 →
`assembleDebug`。

### 发布构建

```bash
./scripts/build-release.sh
# APK：app/build/outputs/apk/debug/app-debug.apk
#      app/build/outputs/apk/release/app-release.apk
```

发布构建使用 R8 压缩 + 资源收缩与手写 Baseline Profile
（`app/src/main/baselineProfiles/`，通过 ProfileInstaller 安装）。
`app/proguard-rules.pro` 中的 UniFFI/JNA keep 规则故意保守——生成的绑定
通过反射/JNI 到达，绝不能混淆。

签名凭据位于**仓库之外**：在构建机上创建指向你的 keystore 的
`~/wavelist-signing.properties`（模式 `600`）：

```properties
storeFile=/home/you/wavelist-release.keystore
storePassword=…
keyAlias=wavelist
keyPassword=…
```

没有该文件，`assembleRelease` 产出未签名 APK。**备份 keystore**：丢失它
意味着后续发布无法原地升级已安装应用。还要注意，发布签名的 APK 也无法
覆盖调试签名的 APK（证书不同）——先卸载调试构建，这会删除其设备上的
歌单/下载。

> **注意：** `gradle/wrapper/gradle-wrapper.jar` 是二进制文件，某些源码
> 快照中可能缺失。若 `./gradlew` 无法启动，用本地 Gradle 安装重新生成
> 一次 wrapper：`gradle wrapper --gradle-version 8.9`。

### 从零安装工具链（Linux，用户级，无需 sudo）

```bash
curl -sSf https://sh.rustup.rs | sh -s -- -y --default-toolchain stable --profile minimal --no-modify-path
export PATH="$HOME/.cargo/bin:$PATH"
rustup target add aarch64-linux-android
cargo install cargo-ndk --locked

mkdir -p ~/Android/Sdk/cmdline-tools
curl -sSfL -o /tmp/cmdtools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
unzip -q /tmp/cmdtools.zip -d /tmp && mv /tmp/cmdline-tools ~/Android/Sdk/cmdline-tools/latest
yes | ~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=$HOME/Android/Sdk --licenses
~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=$HOME/Android/Sdk \
  "platform-tools" "platforms;android-35" "build-tools;35.0.0" "ndk;27.2.12479018"
```

构建脚本默认使用 `~/Android/Sdk`；若你的 SDK 在别处，用 `ANDROID_HOME`
与 `ANDROID_NDK_HOME` 覆盖。

## 开发

**运行 Rust 测试**

```bash
cargo test --manifest-path core/Cargo.toml
```

**运行实时探针**——针对真实服务的端到端冒烟测试：搜索 → 解析 → 以应用的
方式读取完整流（有界 512 KB Range 分块，读到 EOF，必须超过 1 MiB）→
获取相关歌曲 → 完全像应用那样下载歌曲（4 个并行分段，故意中途打断并逐
分段续传，最终哈希与流字节比较）→ 歌词 → 每种流音质模式所选的
itag/码率，省流版本以 ExoPlayer 方式读回 → 导入真实公开 Spotify 歌单
（每首通过搜索 + 评分匹配，打印匹配率，要求 ≥70%）与大于一页浏览的真实
公开 YouTube 歌单（验证 continuation + 200 首上限）。

```bash
cd core
cargo run --features probe --bin probe -- "hindia evaluasi"
```

探针故意严格。早期版本只读前 64 KiB 就通过，而真实播放却在设备上失败——
见下文。

**检查构建出的 APK**

```bash
~/Android/Sdk/build-tools/35.0.0/aapt2 dump badging \
  app/build/outputs/apk/debug/app-debug.apk
```

**约定**

- 生成的代码绝不提交：UniFFI 绑定
  （`app/src/main/java/com/ilwanlabs/wavelist/core/`）与原生库
  （`app/src/main/jniLibs/`）由 `scripts/build-rust.sh` 产生。
- UniFFI 绑定生成必须在 `core/` 内运行；在仓库根目录会以
  `error running cargo metadata` 失败。脚本已处理这一点。
- Cargo `cli` 特性只为构建机上的 `uniffi-bindgen` 二进制存在，绝不编译
  进 Android `.so`。
- UI 字符串为印度尼西亚语；代码标识符为英文。本 README 提供印度尼西亚语
  （默认）、英文与简体中文——使用顶部的语言选择器。

## 设计决策与经验教训

**流 URL 以不显眼的方式与客户端绑定。**
发给 `ANDROID_VR` 与 `IOS` InnerTube 客户端的 URL 只提供文件的前 1 MiB。
该窗口内的小 range 请求以任何 User-Agent 都返回 `206`，但开放式 range
（`bytes=0-`，正是 ExoPlayer 发送的）或任何超过 1 MiB 的 range 都返回
`403`。这已通过独立改变客户端、range 与 User-Agent 的受控实验得到证明；
这不是 User-Agent 或 IP 问题。发给 `VISIONOS` 客户端的 URL 提供完整
文件，包括拖动。因此 `resolveStream` 中的客户端顺序、`StreamInfo` 中的
`clientName`/`userAgent` 字段，以及 HTTP 错误时排除并重试的路径。

**长流请求被限速；有界 Range 分块不会。**
在真实歌曲上实测（3.54 MB，itag 251）：一次完整 GET 用时 101.9 秒
（35 KB/s——与码率成比例的节奏；省流版本以 18 KB/s 同样用时 101 秒），
顺序 512 KB Range 分块用时 3.5 秒（1.00 MB/s），4 个并行分段用时
0.66 秒（5.35 MB/s），而服务器网络基线为 14.5 MB/s。同样的节奏伤害了
播放：ExoPlayer 的开放式 range 以被限速的速度填充缓冲，与用户缓慢的
网络叠加，直到什么都播不了。因此播放用 `ChunkedHttpDataSource`，下载用
分段分块——以及诚实的 UI：每个标签页上的缓冲/错误横幅、客户端备用链，
以及自动音质下调而非默默转圈。

**媒体会话需要显式的 session activity。**
没有 `MediaSession.Builder.setSessionActivity(...)`，在某些 OEM 皮肤
（在 MIUI 上观察到）上点按媒体通知会打开流 URL——进而打开 YouTube
应用——而不是 WaveList。`PlaybackService` 设置指向 `MainActivity` 的
显式 `PendingIntent`
（`FLAG_ACTIVITY_SINGLE_TOP | FLAG_ACTIVITY_CLEAR_TOP`），Media3 的默认
通知提供者将其用作 content intent。

**匿名会话需要 `visitorData`。**
先搜索，然后为 `player` 与 `next` 请求复用会话的 `visitorData`。跳过这
一步会从数据中心 IP 得到 `LOGIN_REQUIRED`，即使同一请求在手机上可行。

**速度即功能。**
预取下一首流 URL 并预热再下一首、按确切显示尺寸请求封面、让进度更新不
重组整个播放器界面、只发布 `arm64-v8a`，并慷慨缓冲（20–60 秒）让播放
在糟糕网络下存活。

**无需 API 密钥导入公开歌单。** Spotify 嵌入页
（`open.spotify.com/embed/playlist/<id>`）内嵌 `__NEXT_DATA__` JSON，
含歌单名与 `trackList`（标题、艺人副标题、毫秒时长）——但只有前 100 首，
即使对更长的编辑歌单也是如此（已用 150 首歌单返回恰好 100 首证明）。
YouTube/YouTube Music 歌单通过 InnerTube `browse` 匿名浏览，
`browseId = "VL" + listId`，每页 100 首加 continuation 令牌；自动生成的
Mix/电台（`RD…`）列表会被拒绝并说明，而不是导入一个不断变化的队列。
通过搜索匹配 Spotify 歌曲采用评分（标题 55%、艺人 30%、时长 15%，
karaoke/翻唱/live/remix/sped-up 扣分，除非源标题要求）并带置信阈值——
低于阈值则如实报告未匹配。2026 年 12 月 18 日，探针匹配了公开 Spotify
歌单 *Top Hits Indonesia* 的 20/20 首，并从公开 YouTube 歌单导入了
200 首（上限，标记为截断）。

## 路线图

- [x] 搜索 → 播放（Rust 核心 + Media3 播放器）
- [x] 歌单 + 我喜欢的歌曲（本地、持久）
- [x] 相关歌曲队列 / 无尽电台、随机、循环、预取
- [x] 离线下载与更智能的元数据/封面缓存
- [x] 同步歌词、主页/推荐、收听历史、应用标志
- [x] 小组件、均衡器、睡眠定时器、Android Auto、省流模式
- [x] 签名发布构建（R8、Baseline Profile）
- [x] 歌单导入（Spotify/YouTube）、JSON 备份、收听统计
- [x] 歌词翻译（印度尼西亚语）+ 罗马化、无缝 + 交叉淡化
- [x] 本地音乐库（MediaStore 文件与在线歌曲混合）
- [x] 桌面应用（Tauri v2，Linux + Windows），`desktop-v*` 发布由
      GitHub Actions 构建；Android 更新器忽略桌面标签
- [ ] 签名桌面构建（Windows 代码签名）——目前构建未签名；应用内检查
      更新已存在
- [ ] Chromecast / DLNA——在 `0.7.2-local-cast` 中评估过，故意**不**
  半成品发布。发现：Default Media Receiver 无需开发者控制台注册
  （自定义/样式化接收器需要，一次性 5 美元），且 Google 将 Opus/WebM 列入
  支持的 Cast 音频格式，因此 WaveList 常用的 itag 251 *可能*能播——但
  未经验证，接收器会直接获取 googlevideo URL（URL 与 IP 绑定，且先前
  实测的普通 GET 限速会绕过应用的分块获取），本地/下载文件需要手机上的
  LAN HTTP 服务器，而发送端栈（play-services-cast-framework + mediarouter
  + AppCompat，R8 前约 3.4 MB AAR，对比约 5.7 MB 发布 APK，
  `FragmentActivity` + AppCompat 主题，需要 Google Play Services）对于
  一个在此无法测试的功能而言是庞大依赖——构建服务器没有可用的 Cast
  设备或 DLNA 渲染器。日后正确做好的要求：真实的 Chromecast/Google TV
  （理想情况下还有 DLNA 渲染器）供测试、Rust 核心中专为投屏挑选的 AAC
  格式作为安全路径、手机上供本地文件用的 HTTP 服务器，以及保留队列/
  相关/交叉淡化/EQ 行为的会话播放器切换设计。在此之前，WaveList 不假装
  能投屏。

## 免责声明

WaveList 是独立的非官方客户端。它与 YouTube、YouTube Music、Spotify 或
Google 无关。它匿名使用 InnerTube API，无账号，且不绕过 DRM 或签名保护；
只使用可直接播放的音频格式。通过非官方客户端访问 YouTube Music 可能违反
YouTube 服务条款——风险自负，仅供个人使用。

## 许可证

© IlwanLabs。WaveList 免费供个人使用。未经 IlwanLabs 书面许可，不得
再分发（转发应用或其代码）。
