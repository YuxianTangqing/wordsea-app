import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 签名：android/keystore.properties（仓外 APP签名钥匙\ 原文拷入，gitignore）；
// storeFile=sihaishumeng-release.jks 纯文件名——file() 相对 app 模块目录解析正好命中
// android/app/sihaishumeng-release.jks。与轻壳同一枚钥匙（同包名+同签名=覆盖安装
// 无缝升级，第三方登录平台绑定包名+签名也靠它）。钥匙缺失=回退 debug 签名（出包后
// 必跑 apksigner verify --print-certs 与上版指纹比对 34bfed46…0711，防 debug 包流出）。
val ksProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.sihaishumeng.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.sihaishumeng.app"
        minSdk = 24
        targetSdk = 36
        // ⭐ 出新版就在这里递增（versionCode 接轻壳 14/1.1.9 继续——覆盖安装线不断）
        // 批② 2.0.0 (15)：wordsea-app 原生工程起线——壳基建 817 行按 core 分层移植
        //   （bridge/web/update/device 四控制器），行为与壳 1.1.9 等价；五 tab 与
        //   social/ ui/ 目录预留待批③④填充。
        // 批⑤R 2.0.1 (16)：首发返修——支付宝授权回跳根治（manifest 补 AlipayResultActivity
        //   scheme filter + 独立 scheme sihaishumengalipay）+ 社交回呼归一 string 契约
        //   （quote 注入；2.0.0 对象直传致 web JSON.parse 必炸=「登录回调异常」）+ busy
        //   僵尸熔断（180s）。
        // 批⑥ 2.0.2 (17)：APP 内第三方绑定原生化——socialLogin 桥增 mode='link'
        //   （微信/QQ/支付宝 SDK 上送 /app-social/link 会话内关联；B站/GitHub 走
        //   /link-social 浮层授权屏）；web 侧绑定按钮 versionName>=2.0.2 门控。
        // 批⑨ 2.0.3 (18)：听书原生化——朗读会话下沉原生前台服务 TtsPlaybackService
        //   （锁屏/后台连读+通知栏三键+耳机线控+定时真可用+进度心跳+token rotate）；
        //   桥增会话五法 ttsStartSession/ttsControl/ttsSessionState/ttsVoices/ttsSetVoice
        //   （音色选择）；TtsController 退役→进程级 TtsEngineHolder（修「引擎启动中
        //   死循环」三坑+多引擎挑选）。
        // 批⑨R 2.0.4 (19)：TTS 引擎兜底真修——Manifest queries 补 TTS_SERVICE（30+
        //   枚举他引擎需要；缺声明=多引擎兜底链空转只剩默认引擎一发）+ 代际令牌防
        //   迟到 onInit 误杀新引擎 + 默认引擎失败记入已试集（不烧冤枉轮）+ 报错文案
        //   带失败码/备选数/已试清单（真机定位器）。
        // 批⑨R2 2.0.5 (20)：朗读推进双保险——部分引擎 onDone 欠奉（站主真机兜底引
        //   擎实录「不断重复一段」=推进死+看门狗 30s 重读循环）；speak 后轮询
        //   isSpeaking 连续两轮静默补发 done（消费方按 utteranceId 幂等），speakGen
        //   代际顶掉（stop/reinit/换引擎自止）。
        // 批⑨R3 2.0.6 (21)：站主 2.0.5 实测双欠奉引擎（onDone+isSpeaking 全谎报）→
        //   第三保险=按字数估算时长到点强制推进（中文≈3.2 字/秒×语速×1.5 系数，正
        //   常引擎上无害空炮）；音色下拉升级「引擎+音色」混合列表（eng:pkg=APP 内换
        //   引擎直达+voice:name 当前引擎音色）——治兜底引擎 voices 空=下拉只剩「自动」
        //   且系统设置换音色生效但 APP 内无法换。
        // 批⑨R4 2.0.7 (22)：⭐「不断重复一段」真根因=TtsSessionManager.advance 结构
        //   缺陷——chunkPos 推进路径从不自增+paraPos 只在 skip/空段走=正常段永远停
        //   在同段第一块循环（与引擎无关所有设备皆然；三轮引擎侧排查全打错靶层）。
        //   修=段内 chunkPos++ 推进+段尽 ++paraPos 连读。音色下拉「只有自动」=懒初始
        //   化期 appCtx/engine 俱空——桥 ttsVoices 首调 warm 预热（引擎条目段同步生效）。
        // 批⑨R5 2.0.8 (23)：⭐音色下拉三修「都是音色·zh 选谁都不变」——①复合唯一键
        //   voice:name#localeTag+按 (name,tag) 去重（站主引擎 voices name 恒 "zh"=N 行
        //   撞同 id，setVoice firstOrNull 恒命中第一条）；②name 形似语言码时标签用
        //   locale 中文显示名（「音色·中文（中国大陆）」）；③桥增 ttsOpenVoiceSettings
        //   一键直达系统语音设置页（厂商专有发音人不经 getVoices() 暴露的唯一正路）+
        //   回程 idle 态自动重 init 生效。
        // 批⑨R6 2.0.9 (24)：⭐自更新链断链修——批⑨R 改版本名直链后 SelfUpdateController
        //   的更新包圈定（URL 文件名==稳定槽固定名）失配=站主 2.0.7→2.0.8 真机实录
        //   「APP 内下载了新包但安装器不自动弹」（下载被当普通附件走公共目录+完成广播
        //   不注册）；放宽为文件名族匹配（稳定名+sihaishumeng-app-v*.apk 双吃）。
        //   +ttsOpenVoiceSettings 三级直达链（站主 ROM 实测 TTS_SETTINGS 未注册=点了
        //   跳设置主页：引擎 settingsActivity〔ServiceInfo 公开字段，「发音人下载」最
        //   可能就是它〕→TTS_SETTINGS raw→ACTION_LANGUAGE_INPUT_SETTINGS〔离目标一
        //   步〕→主页兜底）。站主设备单引擎（「语音设置」）+发音人不走 getVoices()=
        //   APP 内列出不可能（平台限制），直达链+回程自动生效=最优解。批⑧ SDK 顺延
        //   25/2.0.10（等B站工单批 union_id 权限）。
        // 批⑨R7 2.0.10 (25)：R6 直达链站主真机返修——INPUT_METHOD_SETTINGS 落的是
        //   「输入法」页非 TTS（ROM 分页），链首改 TTS 引擎应用本体拉起
        //   （getLaunchIntentForPackage——站主引擎 label「语音设置」，国产 TTS 引擎
        //   应用界面多含发音人管理；无 launcher 落 TTS_SETTINGS raw→输入法→主页）；
        //   web 侧配套=AppDownloadCta 对有桥 <2.0.9 版本加一次性手动安装提示（自举
        //   困境交底：修复在「被升级到的版本」里，2.0.8→2.0.9 那步必手动，此后恢复
        //   自动）。批⑧ SDK 顺延 26/2.0.11。
        // 批⑨R8 2.0.11 (26)：站主令「朗读声音里选出音色（换思路）」——厂商引擎发音人
        //   不经 getVoices() 暴露（平台限制，R5~R7 三轮实证），改 setPitch 声线档
        //   承接（全引擎通用）：下拉=引擎/音色/声线三族（声线·低沉 0.7/明亮 1.3/
        //   尖细 1.6），单选语义（真音色选中=声线回中性；空串=全重置治 pitch 残留）；
        //   ⭐直达链 ttsOpenVoiceSettings 随站主令退役（站主 ROM 无 TTS 深链+引擎无
        //   launcher=落输入法页无用）。批⑧ SDK 顺延 27/2.0.12。
        // 批⑩ 2.0.12 (27)：仿真翻页原生动画层（M355，起点/番茄式整页圆柱卷曲）——
        //   core/flip/ 四件：FlipInterceptorLayout 手势容器（横拖超 slop 接管，
        //   ViewPager 经典模式+requestDisallowInterceptTouchEvent 防 SwipeRefreshLayout
        //   抢）+CurlPageView 卷页盖层（条带绘制，透明洞模型=卷曲露 WebView 实时新页，
        //   终态全透明撤层零跳变；跨章 hold 画 bg 遮加载间隙）+FlipController 会话状态
        //   机（PixelCopy 拍起手帧一张/双张复用位图/fastForward 会话串行）+FlipDynamics
        //   （flip-dynamics.ts 直译，θ 判据与网页同源）。桥增三法 nativeFlipSupported/
        //   setFlipIntercept/requestPageFlip（24/25 恒 false=面板藏档）；事件回投
        //   __wsPageFlip settle/rollback/done/fail。web 是决策大脑（翻页决策/跨章/进度），
        //   native 是效果器（批⑨ 听书同构）。批⑧ SDK 顺延 29/2.0.14。
        // 批⑩R 2.0.13 (28)：真机返修「选仿真翻页弹降级提示」——三管齐下：①桥三法
        //   全链 runCatching+Log.e（任何未预见异常不回抛 JS/不崩主线程）；②PixelCopy
        //   失败/超时→软件绘制回退（rootView.draw——站主 ROM PixelCopy 兼容面，慢
        //   50-150ms 保功能）；③拦截层手势链总防护。
        // 批⑩R4 2.0.14 (29)：效果打磨四件（站主「一闪就过去+粗糙+文字突然放大」）——
        //   ①预拍缓存（settle 后 300ms 后台备下一手起手帧+pageGen 代际守卫）+即时亮相
        //   （位图未到先亮纸底色跟手）=治「按住死一下再跳」；②终态离屏过渡（θ150→170
        //   整纸滑出，治 25% 残贴跳变闪屏）；③⭐弃 PixelCopy 全软件绘制（站主 ROM
        //   PixelCopy SUCCESS 但帧错位=裁剪拉伸「文字突然放大」实锤；软件 draw 所见
        //   即所得）+physRect 改 web 声明 dpr 权威换算；④手感：满值拖距 0.62W+松手
        //   补间 1.5 系数+条带 24+暗峰 sin² 缓入+卷筒 0.15W。
        // 批⑩R5 2.0.15 (30)：站主「一滑没松手就变下一页/动画看不到/捏页角无反应」——
        //   ①⭐拖动态 θ 封顶 150°（离屏滑出段只留松手动画——R4 的 0.62W 拖距+离屏
        //   过渡叠加过度修正：快滑 θ 冲 165+ 盖层几乎全程透明=底下新页裸露=「一闪
        //   即逝」真凶）；②角部捏起热区（页角 22% 区轻拖 6px 任意方向即锁，角位定
        //   方向右角=下一页/左角=上一页，θ 用综合行程 hypot(dx,dy)）。
        // 批⑩R6 2.0.16 (31)：⭐几何范式重做——经典 PageWidget 贝塞尔（站主携技术材料
        //   探讨定稿）：折痕=AF 中垂线弧化（两段 quad，弧顶随行程内凹）；背面=位图
        //   沿折线反射镜像+暗化（素色纸背退役）；双投影（折痕弧 stroke 渐变+背面
        //   暗化）；F 点驱动替代 θ（行程比例判阈+hermite 对 t 插值+尾段 fade 渐出）。
        //   绘制序天然分界（整页位图+镜像盖翻起区）——全程 INTERSECTION 裁剪
        //   （硬件加速 Canvas 不支持 Region.Op.DIFFERENCE）。
        // 批⑧ SDK 2.0.17 (32)：B站登录/绑定换 accountoauth SDK 单路（BiliSdkAuth——
        //   拉起B站客户端授权，未装自兜 SDK 内置 H5；BiliAuthActivity 浮层网页流退役
        //   但保留给 GitHub 绑定）。⚠️预备内测批：union_id 探针复验（服务器回填脚本）
        //   通过前不发正式窗——web 侧端点 BILI_MOBILE_* 双键仍留空=404 隐藏，真机
        //   内测验收只到「拉起授权页+取消」（union_id 未批走完授权=openid 键裂号）。
        //   探针 ❌ 则本版本号作废（下批顺延 33/2.0.18 记档）。
        // M362 批3 2.0.18 (33)：听书×段评语音联动（advance 拆块/段推进+四档插播
        //   off/before/after/replace——原生缺省 off=dormant，web 起播显式下发；F1 存量
        //   修复：beginChapter 起播段 off-by-one 每章跳首段）+壳内麦克风（RECORD_AUDIO+
        //   onPermissionRequest 挂起件——批3 前壳内录音按钮恒不渲染的闸解除，web 侧
        //   voiceRecorderSupported 版本门 ≥2.0.18）。批⑧ SDK 代码随线性史在包（预备
        //   内测态不变：BILI_MOBILE_* 双键留空=端点 404 隐藏，union_id 工单批复后探针
        //   复验再转正）。内测直装批：web 半边（va 下发/设置行门控同版本）先部署无害
        //   ——门控 compareVersions 2.0.17<2.0.18 自隐藏。
        // 五十一批 2.0.19 (34)：装机反馈返修两件——①麦克风预授权桥 ensureMicPermission
        //   （web getUserMedia 之前先要 RECORD_AUDIO：2.0.18 竞态=系统弹框期页面失焦
        //   Chromium 取消挂起的 WebView 请求，「权限给了仍报无法访问麦克风」根治；弹框
        //   挪到挂起请求之外，用户允许后 onPermissionRequest 恒走「已授→直接 grant」
        //   快路；onPermissionRequestCanceled/req==null 两处 Log.w 留证）。
        //   ②听书语音插播换装 Media3 ExoPlayer——MediaPlayer 解不了浏览器 MediaRecorder
        //   产物 webm/opus（站主真机实锤：段评列表 WebView 能播、听书四档全不播=解码
        //   差异）；ExoPlayer 自带 Matroska/Mp4 抽取器+统一 MediaCodec 管线（平台
        //   c2.android.opus.decoder API21+ 强制），STATE_ENDED 走 EOS 不依赖 webm 头部
        //   时长；VoiceClipPlayer 全方法自包含 main 线程收敛（MediaPlayer 容忍跨线程、
        //   ExoPlayer 跨线程抛 IllegalStateException——桥直调 start() 的存量松动不再
        //   依赖调用方线程纪律）；onPlayerError 错误码三态（IO/解析/解码）Log.w 留证
        //   =换装本身即判定实验。web 半边（B 预检+文案）同批先部署无害（typeof 特征
        //   探测，无桥走原路）。
        // 五十三批 2.0.20 (35)：听书×段评联动「开头静音跳过」——方式三档 off/fixed/
        //   auto（web 起播下发+热更，缺省 off=dormant 双向零迁移）：VoiceClipPlayer
        //   READY 后起播前 seekTo(skipMs)（失败静默按 0 播不阻断朗读）；auto=按每条
        //   录音实测开头静音（segments va.l）跳，无实测值回落 fixed 档。web 半边
        //   （设置行/下发/录音检测）先部署无害——面板行门控 ≥2.0.20 自隐藏、旧壳
        //   optString 忽略新键。
        // ⭐五十三批热修 2.0.21 (36)：站主真机实锤 2.0.20 的 seekTo 让插播整个不播
        //   （MediaRecorder webm seek 不可靠）——跳过实现换**静音起播**（skipMs 后恢复
        //   音量，零寻址零风险、听感与 seek 等价）；web 侧同批：设置行门控与下发门
        //   提到 ≥2.0.21（2.0.20 用户升级前强制 off=不触发坏播放）。⭐自更新链按
        //   versionName 比较（SelfUpdateController ?v= 闸）——必须升名，否则
        //   2.0.20(35) 用户被「已是最新版本」挡住拿不到修复。
        // 五十四批 2.0.22 (37)：站主真机实锤 2.0.21 的静音起播不算跳过（开头本就是
        //   静音，静音掉静音=听感零变化）——真跳过=听书插播优先播 WAV 伴件并真 seek
        //   （WAV 头带精确时长 seek 可靠；webm 无时长头恒不 seek——2.0.20 毁插播教训）；
        //   TtsSessionManager 收 va.w（WAV 裸文件名）播 WAV、VoiceClipPlayer READY 后
        //   seekTo+时长守卫；同批：录音自检诊断（MainActivity 原生 AudioRecord 探针
        //   +ShellBridge micProbe 桥——判别「麦克风被其他应用占用」真凶）。web 侧同批：
        //   设置行门控与下发门升 ≥2.0.22。⭐同上：自更新链按 versionName 比较必须升名。
        // 五十五批 2.0.23 (38)：站主实锤 2.0.22 起播前 seek 让跳过档再次毁插播
        //   （「不跳过能播/跳过档不播」）——跳过改零 seek：WavSlicer 下载+纯字节剪裁
        //   →本地文件从 0 播（失败回落远端不跳）；VoiceClipPlayer 永久删 seek 能力。
        //   同批：⭐App 原生录音链（OPPO 安卓 11 真机壳内 WebView getUserMedia 恒
        //   NotReadableError）——NativeMicRecorder（AudioRecord 直录 16kHz WAV+硬超时+
        //   绝不占麦）+ShellBridge micRec* 全同步桥面+分块拉取；探针加固（1.5s 原生
        //   看门狗绝不再「无自检行」）。web 侧同批：跳过门控升 ≥2.0.23（2.0.22 用户
        //   升级前强制 off=不触发坏播放）。⭐同上：自更新链按 versionName 比较必须升名。
        // 五十六批 2.0.24 (39)：站主实录 App 点录音「从不弹系统权限框」（micRecStart
        //   只查不请求+预检桥失效无自愈）——权限请求收进 start 自身：缺权限单飞 launch
        //   系统框+阻塞等待（≤120s），拒绝/超时返 false+startError='perm'；桥加
        //   micRecStartError/micRecOpenSettings（「去设置」直达授权页）。⭐自更新链按
        //   versionName 比较必须升名。
        // 批⑧R 2.0.25 (40)：B站安卓平台并入网页应用（同 client_id 双平台）——SDK 登录
        //   openid 与网页流一致=免 union_id 桥。内测直装批：转正=站主真机同号实测绿后
        //   常规三件套窗（site.ts 2.0.25+三套版本锚+APK 双名）。⭐自更新链按
        //   versionName 比较必须升名。
        // M376 2.0.26 (41)：听书闪退全量防御——安卓 7.x 点听书必崩根治（通知按钮
        //   getForegroundService API26 越级调用回落 getService）+OEM 引擎三裸调防护+
        //   切块代理对意识+WebChannel 注入防护/解绑+崩溃兜底（落盘+启动弹窗反馈进
        //   站内反馈通道）。⭐同上：自更新链按 versionName 比较必须升名。
        // M377 2.0.27 (42)：听书暂停失效+概率闪退全量防御——通知四键改 getService
        //   （拆除 fgRequired 10s 超时雷：2.0.26 首份崩溃上报=OPPO ColorOS 冻结拖窗
        //   RemoteServiceException 实锤）+onCreate 即进前台（ARGS 迟到兜底）+
        //   preparing 期暂停=取消启动（会话代际令牌防迟到回调复活）+冷拉起空会话收摊。
        //   ⭐同上：自更新链按 versionName 比较必须升名。
        // M378 2.0.28 (43)：暂停失效+通知崩溃根治——①compact 下标按键数自适应+会话
        //   （MediaSession+PlaybackState）先于首个张贴（2.0.27 vivo/API36 崩溃=2 键
        //   窗口硬编码下标 2 越界+无 token 张贴实锤）；②start 即 emit("start")（web
        //   active 门立真=preparing 窗页内暂停直达取消分支）；③preparing 期通知钮=
        //   暂停（取消启动，原显示播放=resume 空转）；④maybePrefetch 起播窗守卫（防
        //   垃圾拉章吞真拉章卡死）；⑤resume 裁剪下载窗分支（防双声道+跳段）；⑥
        //   stateJson preparing 快照+无条件冷拉起收摊（防僵尸通知）。
        //   ⭐同上：自更新链按 versionName 比较必须升名。
        // M379 2.0.29 (44)：暂停失效第三次根治——①Engine.hardStop「必然静音」（stop+
        //   空串 QUEUE_FLUSH 强制清队列+600ms 复验补一轮；OEM 引擎忽略 stop() 的经典
        //   绕过，vivo 系实录）；②章边界拉取窗暂停=挂起（hasPlayedOnce 判别——旧码
        //   M377 取消语义误杀「读到章末、下章拉取中点暂停」的整会话）；③诊断磁带
        //   （最近 200 条会话/引擎流水，桥 ttsDebugTape+崩溃文件附带——再报障可直取
        //   真凶序列）。⭐同上：自更新链按 versionName 比较必须升名。
        // M380 2.0.30 (45)：暂停失效第四次根治（2.0.29 磁带实证）——①start() 状态机
        //   部分串行化主线程（binder 直跑与 posted 的 stop 竞争乱序=「stop 后声音又响」
        //   +重入对代际误杀；main 队列=先 stop 收摊再 start，代际天然一致）；②
        //   stopSession 补 sessionGen++（任何停止作废在途 start 的 ensure/拉章回调）+
        //   ensure 回调补 state 门（双保险）；③hardStop 600ms 复验轮加代际门（新
        //   speak 已入队=复验轮作废——2.0.29 磁带「必然静音」补刀误杀新会话 s2 根治，
        //   OEM 忽略 stop 原场景照常补刀）；④桥 ttsWebNote（web 决策灌注进同一盘磁带，
        //   终结「暂停按压零痕迹」盲区）。⭐同上：自更新链按 versionName 比较必须升名。
        // M381 2.0.31 (46)：①通知四键补图标（2.0.30 前 addAction icon=0=按键点击区在
        //   但不可见——站主「点了有效果就是看不到」；5 个 ic_notif_* vector，暂停/播放
        //   随态换图标）；②随 web 2.0.35 同批：暂停/停止发送层根治在 web 侧（桥方法
        //   必须挂宿主调用——脱宿主调用=Java bridge TypeError 被吞，本仓无改动）。
        //   ⭐同上：自更新链按 versionName 比较必须升名。
        // M382 2.0.32 (47)：长按图片保存（站主报障「App 内无法像手机浏览器一样长按
        //   保存」）——桥 saveImage（host 白名单）+ ImageSaver（29+ MediaStore 零权限
        //   Pictures/四海书盟；≤28 WRITE_EXTERNAL_STORAGE 运行时授权+DownloadManager
        //   公共 Pictures）+ manifest 老权限 maxSdkVersion=28 声明；web 侧长按两键菜单
        //   随 web 2.0.36 同批。⭐同上：自更新链按 versionName 比较必须升名。
        // M387 2.0.33 (48)：微信/QQ 分享卡片（站主报障「web 端粘贴链接不出卡」=微信
        //   新域名观察期；App SDK 卡片消息不受限——息壤同款机制）。桥 shareToWechat/
        //   shareToQq（host 白名单+未装检测返 false）+ WechatShare（Webpage 消息+缩略
        //   图后台下载压缩≤32KB）+ QqShare（shareToQQ/shareToQzone 网络图自抓）+
        //   WXEntryActivity 收 SendMessageToWX.Resp 静默；web 侧随 web 2.0.41 同批
        //   （特征探测老 APK 无桥回落复制）。⭐同上：自更新链按 versionName 比较必须升名。
        // M398 2.0.34 (49)：仿真翻页重做=真圆柱卷页条带引擎（CurlGeometry=web M342
        //   flip-curl 直译；批⑩R6 贝塞尔平面镜像退役——站主拍板「远不如起点/番茄」）。
        //   任意位置跟手卷起（拦截器任意方向 slop 锁）+纸背/动态投影/脊线高光；
        //   供图管线/事件桥/edge 阻尼零改动。⭐同上：自更新链按 versionName 比较必须升名。
        // M399 2.0.35 (50)：仿真翻页三次重做=对角折线卷页引擎（站主实测 R7「跟手感差/
        //   回弹与翻页动画生硬/卡顿掉帧」——Harism 式：折线过手指+书脊侧对角锚角、
        //   卷曲纸长全量卷起（小拖即大卷=即时响应）、平铺侧绕书脊刚体扭转、纸背=
        //   前页镜像透墨、命名缓动（easeOutQuint 回弹+60ms 落定/easeInOutQuart 完成）、
        //   零每帧分配（ClipBuf/条带缓冲复用+自适应步长+相邻带合并+去整页离屏层）。
        //   供图管线/事件桥/edge 阻尼零改动。⭐同上：自更新链按 versionName 比较必须升名。
        versionCode = 50
        versionName = "2.0.35"
    }

    signingConfigs {
        if (ksProps.isNotEmpty()) {
            create("release") {
                storeFile = file(ksProps.getProperty("storeFile"))
                storePassword = ksProps.getProperty("storePassword")
                keyAlias = ksProps.getProperty("keyAlias")
                keyPassword = ksProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // 纯 Kotlin 无反射面（SDK 进包后按需补 keep）——R8 直开
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig =
                if (ksProps.isNotEmpty()) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    // 批③（2026-10-30）：原生登录四件
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // 微信 OpenSDK（Maven Central，aliyun public 代理可达）
    implementation("com.tencent.mm.opensdk:wechat-sdk-android:6.8.40")
    // QQ 互联 open-sdk：3.53.0 是 JCenter 遗物（Central 无），靠 aliyun public 代理
    // 拉取（2021 lastUpdated）。真机若遇 2024-06 平台政策不兼容 → 换 wiki.connect.qq.com
    // 手动 open_sdk_3.5.17_lite.jar 入 libs/ 并删此行（API 面兼容）。
    implementation("com.tencent.tauth:qqopensdk:3.53.0")
    // 支付宝 App 登录：官方 SDK 自 15.8.09 起 Maven 分发（Maven Central，aliyun
    // public 代理同步）——原「极简版 AAR 手动下载」待办作废（15.8.42 全量仅 460KB，
    // consumer proguard 随 AAR 自动生效；回跳接收器 AlipayResultActivity 声明在 AAR
    // manifest 内，走显式组件不占 sihaishumeng scheme）。
    implementation("com.alipay.sdk:alipaysdk-android:15.8.42")
    // 批⑧ B站 accountoauth SDK：无 maven 分发，官方 zip 手动 AAR 入 libs（24.9KB；
    // consumer proguard.txt 随 AAR 自动生效）。拉起=隐式 VIEW bilibili.oauth://main
    // （queries 须 scheme 形态）；未装B站客户端自兜 OauthWebActivity（H5 授权页，
    // AAR manifest 自带声明）。SDK 出包 gate 在 union_id 探针复验通过之后。
    implementation(files("libs/accountoauth-2.0.0.0.aar"))
    // 五十一批：听书段评语音插播放器（Media3 ExoPlayer——MediaPlayer 解不了 webm/
    // opus；自带抽取器+统一 MediaCodec 管线；consumer rules 随 AAR 自动生效=R8 直开
    // 兼容）。只此一个 artifact：官方无 decoder-opus 之类 Maven 件（软解 Opus=ffmpeg
    // 扩展须源码自编）——网上第三方预编译 AAR=供应链风险禁用。Opus 解码走平台
    // MediaCodec（c2.android.opus.decoder API21+ 强制，minSdk 24 全覆盖）。
    implementation("androidx.media3:media3-exoplayer:1.8.0")
}
