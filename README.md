# Boost-Android — 手机遥控端（Boost / DSH）

手机作为遥控端，通过局域网控制运行在电脑上的 DSH 宿主：查看/新建会话、收发消息、流式查看回复、
批准/拒绝工具调用、浏览与传输工作区文件。**Agent 循环、模型调用与工具执行全部留在电脑端**，
手机不做任何本地推理。

唯一契约文档：\`D:\Boost\Boost-Connecter\PROTOCOL.md\`（文档版本 1.0.0，协议主版本 \`X-Boost-Protocol: 1\`）。
本仓库只实现其中「手机侧」的部分，字段名、错误码、状态码与时序全部以该文档为准。

> **交接状态（2026-12-26）**：已完成 DSH 插件端 ↔ Android 端联调并修复配对阻塞项（`/remote/pair/*` 独立路由与顶层 JSON body、`PairDeviceRequest` 必填字段序列化、配对完成后的 `pair/ack`）。详细交接单、已做验证和待真机验收项见 [`D:\Boost\Boost-Connecter\HANDOFF-ANDROID.md`](D:\Boost\Boost-Connecter\HANDOFF-ANDROID.md)。

---

## 构建与安装

\`\`\`powershell
cd D:\Boost\Boost-Android
.\gradlew.bat :app:assembleDebug        # 产物：app\build\outputs\apk\debug\app-debug.apk
.\gradlew.bat :app:testDebugUnitTest    # 契约测试
adb install -r app\build\outputs\apk\debug\app-debug.apk
\`\`\`

环境：AGP 9.5 / Kotlin 2.2.10 / compileSdk 37 / minSdk 28，Compose BOM 2025.12。

## 测试步骤（由你执行）

1. 电脑端先启用 DSH 的 **boost-connecter** 插件，LAN 数据面端口默认 **18396**。扫码/局域网验证码需同一局域网；手动 Token 可公网反代。
2. 首页只展示已配对的电脑；点右上角 **+**，三种连接方式任选其一：① **扫码直接连接** → 扫描电脑面板二维码，自动取回 token；② **局域网验证码** → 选择搜索到的电脑 → 点「连接并在电脑上显示验证码」→ **电脑 DSH 自动弹出 6 位验证码窗口** → 在手机输入该验证码；③ **手动 Token** → 填写电脑地址与从桌面复制的临时 Token。
3. 手机把永久令牌写入 Keystore 加密存储，用 \`health\` 校验 \`hub.deviceId\` 后 ack 配对票据；无需再在桌面点确认。
4. 首页 → 打开电脑 → 会话列表 → 打开会话 → 发消息 → 观察流式回复。
5. 想测审批：电脑端把该会话的「手机审批」打开并选择这台设备 → 手机出现审批卡片 → 允许 / 拒绝。
6. 文件页：下载（断网后按 \`.part\` 实际长度续传）、上传（分块 + 服务端偏移校准）。
7. 解除配对：在 DSH 设置页或手机首页的配对设备上点「解除配对」，双方都会先弹二次确认；任一方确认后另一端自动同步清除（DSH 仅保留成功配对的当前设备，不保留历史记录）。
8. 聊天页顶部设置图标可打开「模型与思考」面板，切换 DSH 真实模型与思考强度；设置页可开关对话“详细折叠”（默认开启）并选择主题色（默认黑白）。
9. 会话页只显示未归档会话，并按 DSH 项目（workspace）分组；聊天页向左滑动可返回会话页（带跟手位移与回弹动画）。
10. 会话页隐藏没有任何消息的空白“新会话”；新建会话成功后直接进入该会话。聊天页一次加载最近 200 条 durable 事件，历史更长时顶部出现「加载更早消息」可继续向前翻页。
11. 新建会话必须先在 BottomSheet 里选择 DSH 工作区，再创建并进入；同一工作区的空白新会话会复用。聊天页的模型/思考强度入口位于标题栏下方工具栏。
12. 聊天页模型栏下方显示 DSH 实时队列：每条排队消息可「立即发送」（steer 插入当前回合）或「移除」；队列变化通过 SSE 实时更新。
13. 电脑控制等权限申请会出现在聊天页：「权限申请」卡片显示本地化问题/说明与对象，点「同意」或「拒绝」回传 DSH；可记住的决定额外提供「始终允许/始终拒绝」。通用 ask_user 问题渲染为可选项提交。
14. 双向直传文件：手机首页右上角上传图标选文件发给电脑，电脑端置顶弹窗点「接收」后上传到电脑 Downloads；电脑端设置页「发送文件到手机」选文件，手机任何页面都会弹出接收确认，同意后保存到系统 Downloads。默认平铺保存，接收弹窗可勾选「保持原目录」；设置页「文件接收」可改默认。

15. 「用 Boost 传输文件」：应用已在系统注册为任意本地文件的打开方式（`ACTION_VIEW`，`content://` / `file://`，`*/*`）与单文件分享目标（`ACTION_SEND`）。在手机文件管理器里对文件点「打开方式 → Boost」，或在其他应用里「分享 → Boost」，应用会直接弹出「发送到哪台电脑？」并走与首页上传按钮相同的直传流程；已在前台时通过 `onNewIntent`（`singleTop`）复用当前实例。

## 界面与品牌

- **设计系统**：严格按 Material Design 3 实现。色板、字阶、圆角、动效令牌分别在
  `ui/theme/Color.kt`、`Type.kt`、`Shape.kt`、`Motion.kt`，浅色与深色两套完整方案。
- **深色模式**：跟随系统（`isSystemInDarkTheme`），所有界面只使用主题色角色，
  没有硬编码前景/背景色；状态栏与导航栏图标随主题反色。
- **动效**：MD3 时长与缓动曲线（`BoostMotion`）。首页刷新图标旋转、局域网搜索脉冲、
  配对页扫描线与阶段过渡、会话列表与文件列表入场动画、传输进度平滑过渡。
- **品牌**：应用名为 **Boost**，`logo.svg` 是标记的唯一几何来源，
  `tools/build_logo_vectors.py` 由它生成 `drawable/ic_boost_logo.xml`（应用内标记）与
  `drawable/ic_launcher_foreground.xml`（自适应图标前景，沿用 `logo.png` 的原始取景，不额外放大）；
  顶栏标题处显示矢量 Logo；各密度传统图标由 `tools/generate_launcher_icons.py` 从 `logo.png` 生成。

## 代码地图

\`\`\`
app/src/main/java/nanbin/boost/
├─ BoostApp.kt                 Application + AppContainer
├─ MainActivity.kt
├─ protocol/                   契约层：信封、错误码、DTO、令牌格式、SAS、二维码校验
│   ├─ BoostJson.kt  Envelope.kt  Errors.kt  Ids.kt  Dto.kt
├─ net/                        传输层
│   ├─ Http.kt                  OkHttp 基线（不跟随重定向、禁缓存、不自动重试）
│   ├─ BoostClient.kt           13 个白名单 RPC（无通用 invoke 透传）
│   ├─ Sse.kt                   SSE 线格式解析（durable / ephemeral / control）
│   ├─ Discovery.kt             mDNS(NsdManager) + UDP 广播兜底（nonce 校验）
│   ├─ Retry.kt                 指数退避 + jitter + Retry-After
│   └─ TransferPolicy.kt        下载/上传状态分流（纯函数，可单测）
├─ security/SecureStore.kt     Keystore + EncryptedSharedPreferences 保存令牌
├─ data/                       持久化
│   ├─ EventsStore.kt           boost_events.db：event_cursors + transcript（与游标同事务）
│   ├─ TransferStore.kt         boost_transfers.db：downloads + uploads
│   ├─ SettingsStore.kt         DataStore（非敏感设置）
│   └─ AppContainer.kt          手写依赖装配
├─ work/                       断点续传
│   ├─ DownloadWorker.kt        206 追加 / 200 覆盖 / 416 判定完成 / 412·410 重对齐
│   ├─ UploadWorker.kt          分块上传 + 409 offset_mismatch 校准
│   └─ TransferSupport.kt       共用：路径、sha256、前台通知
└─ ui/                         Compose UI
    ├─ Nav.kt                   home / pair / sessions / chat / workspace
    ├─ home/    已配对电脑、局域网发现候选
    ├─ pair/    扫码 → 校验 → 配对轮询 → 取令牌 → ack
    ├─ sessions/ 会话列表、新建会话
    ├─ chat/    流式气泡、工具卡片、审批卡片、连接状态指示、resync 对账
    ├─ workspace/ 目录浏览、下载/上传、传输进度
    └─ scan/    CameraX + ZXing 扫码
\`\`\`

## 协议实现对照

| 协议章节 | 实现位置 |
|---|---|
| §3.1/3.3/3.4 信封、请求头、错误信封 | \`protocol/\`、\`net/Http.kt\` |
| §4.1 令牌格式与 SAS | \`protocol/Ids.kt\`、\`security/SecureStore.kt\` |
| §5 发现（mDNS + UDP 兜底） | \`net/Discovery.kt\` |
| §6 配对（QR / SAS / 状态机 / 三端点） | \`ui/pair/PairViewModel.kt\` |
| §8 白名单 RPC 与参数语义 | \`net/BoostClient.kt\` |
| §9 HTTP 基线、超时、重试 | \`net/Http.kt\`、\`net/Retry.kt\` |
| §10 SSE 事件模型、重放、resync、中断对账 | \`net/Sse.kt\`、\`ui/chat/ChatViewModel.kt\` |
| §11 审批归属与 fail-closed | \`ui/chat/ChatScreen.kt\`（仅允许一次 / 拒绝） |
| §12.3/12.4 下载与上传 | \`work/DownloadWorker.kt\`、\`work/UploadWorker.kt\` |
| §13 三个独立持久化域与续传 | \`data/\`、\`work/\` |
| §14 错误码目录 | \`protocol/Errors.kt\` |

## 安全基线对照（计划 §安全基线 1–8）

1. 手机只连 **18396** 数据面；不访问 DSH 主端口，也不访问 28814 控制面。
2. 所有 \`/remote/*\` 请求都带 \`Authorization: Bearer <token>\`（\`net/Http.kt\` 统一注入）。
3. 二维码里只有配对票据，永久令牌只在 \`pair/status\` 的 confirmed 响应里出现，写入 Keystore 加密存储。
4. 只有白名单方法：\`net/BoostClient.kt\` 中 13 个固定方法名，没有 invoke/proxy/任意主机端口参数。
5. 令牌存 Keystore 支撑的 \`EncryptedSharedPreferences\`；\`allowBackup=false\` 且备份规则排除该文件；令牌不进日志、不进 URL。
6. 只发送根内相对路径，宿主机绝对路径由服务端做 canonical 校验（第 12.1 节）。
7. 收到 401 或 \`revoked\` 帧即删除本地令牌并停止重连（\`ChatViewModel.onAuthInvalid\`）。
8. 令牌由服务端生成，手机只做形状校验（永久 114 / 配对 119 / 控制 102 字符）。

## 已知取舍与限制

- **明文 HTTP**：协议 v1 就是明文（PROTOCOL D8 / §2.4）。只在可信私有局域网使用，禁止端口转发到公网。
- **持久化用系统 SQLite 而不是 Room**：协议 §13.1 只硬性要求「事件续传状态」与「文件续传状态」分开持久化，并明确允许非 Room 实现；用两个独立数据库文件（\`boost_events.db\` / \`boost_transfers.db\`）满足该约束，同时避免额外注解处理器。若要换成 Room，只需替换 \`data/\` 下的两个 Store。
- **下载落盘位置**：应用私有目录 \`filesDir/transfers/<localId>/<name>\`，先写 \`<name>.part\`，校验长度与 sha256 后原子改名，目标名在完成前不会出现半文件。上传源文件来自系统文件选择器（SAF）。
- **审批只有「允许一次 / 拒绝」**：协议没有「总是允许 / 本会话允许」。
- **推理增量不可回放**：断线后 \`assistant.delta\` 草稿按 §10.9 灰显标为「连接中断」，最终结果只以 \`session.history\` 为准。
- **发现不等于认证**：mDNS/UDP 结果只是候选地址，真正的身份由 \`health.hub.deviceId\` 与本地配对记录比对决定。
- 消息渲染：内置零依赖 Markdown 显示器（标题、粗体/斜体/删除线、行内代码、可点击链接、围栏代码块、引用、有序/无序列表、表格、分隔线），最终消息与流式草稿都走 Markdown 渲染；不支持 HTML 嵌入与富图片渲染。
- 尚未做：多会话同时订阅（SSE 每次只开当前会话）、图片/附件的富显示、通知推送。

## 单元测试

\`app/src/test/java/nanbin/boost/ProtocolContractTest.kt\`（MockWebServer）：
SAS 测试向量、令牌格式与长度、二维码校验（过期 / 票据不匹配 / 回环地址）、RPC 请求头、成功与错误信封、
401 停止重试、3xx 不跟随、SSE 三类帧解析、下载状态分流（206 / 200 / 416 完成 / 416 不一致 / 412 / 410 / 401 / 5xx / 3xx）、
上传状态分流（200 / 409 offset_mismatch / 409 checksum_mismatch / 410 / 401 / 5xx）。
