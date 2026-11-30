# Changelog

## [v0.1.48] - 2026-11-30

### English

- Combine the Xiaomi CarWith cockpit with the verified Phase 2c.5 Bluetooth, Wi-Fi, and session lifecycle changes.
- Stop automatic reconnect for the affected vehicle after terminal MFi failure. Show the reason in diagnostics and keep manual reconnect available.
- Check GitHub Releases from the settings page. Verify the APK checksum, app identity, version, and signing certificate before opening the Android installer.
- The Buick E2LB vehicle connection still requires an authorized MFi verifier and in-vehicle validation.

### 简体中文

- 将小米车联座舱界面与 Phase 2c.5 已验证的蓝牙、Wi-Fi 和会话收尾改动合并。
- 遇到终态 MFi 认证失败时，停止该车机的自动重连并显示原因，保留手动连接入口。
- 设置页从 GitHub Releases 检查更新。打开 Android 安装器前校验 APK 摘要、包名、版本和签名证书。
- 别克 E2LB 车机连接仍需获授权的 MFi 验证器和实车验证。

[比较界面版与整合版源码](https://github.com/1092679281/Android-/compare/d4125e1b24bbaffd37379bd1ac7577857bfd643d...maintenance/r58.5-lifecycle-and-identity)


## [v0.1.45-test.1] - 2026-11-27

> R58: fail closed on unverified MFi responses and use reliable iAP2 ACK/retransmission for E2LB 0x4300. Production MFi cryptographic verification remains unavailable until authorized trust material and licensed algorithm profile are supplied.

### English
- Stop sending 0xAA05 after a merely structural 0xAA03 response; production defaults to a fail-closed verifier and does not advance to 0x4300/Wi-Fi without verified certificate-chain and challenge-signature evidence.
- Apply the same fail-closed rule to the virtual iAP2 tunnel: no 0xAA05, authentication callback, success memory, or MIB3 burst on unverified response or timeout.
- Do not let historical unverified-auth milestones clear the diagnostic MFi blocker.
- Send E2LB 0x4300 as an ACK-tracked reliable control frame with bounded retransmissions; wait for its exact cumulative ACK, reject 0x4301 without that ACK, and refuse ACK-incapable transports instead of falling back to fire-and-forget.
- Require 0x4301 or an independently verified invite/Wi-Fi handoff before accepting an E2LB endpoint.
- Add regression tests for fail-closed MFi behavior, ACK/retransmission, retry exhaustion, and no-start endpoint rejection. Synthetic verifier fakes exist only in test source and do not validate real MFi cryptography.

### 简体中文
- 0xAA03 仅结构有效不能触发 0xAA05；生产默认 verifier fail-closed，未经证书链和挑战签名密码学验证不得继续 0x4300/Wi-Fi。
- 虚拟 iAP2 隧道同样禁止未验证应答/超时后发送 0xAA05、认证回调、成功记忆或 MIB3 突发。
- 历史未验证认证里程碑不能清除诊断中的 MFi 阻塞。
- E2LB 0x4300 改为可靠链路帧，等待精确累计 ACK 与有界重传；未确认 0x4300 时即使收到 0x4301 也不放行，不支持 ACK 的链路直接失败。
- E2LB 必须收到 0x4301 或独立可信的邀请/Wi-Fi 交付证据，才接受端点。
- 增加 MFi fail-closed、ACK/重传、重试耗尽和端点交付回归测试。测试专用 verifier 不代表真实 MFi 密码学验证。


## [v0.1.43-test.1] - 2026-11-27

> R56 strict IP-literal validation for AirPlay endpoint candidates. This prevents hostnames and malformed numeric strings from being treated as receiver IP addresses; it does not claim to fix the E2LB vehicle startup failure.

### English
- Replace the permissive dotted-string IPv4 check with strict four-octet decimal validation (0..255); reject DNS names, malformed octets, ambiguous leading-zero forms and IPv4 strings with scopes.
- Replace prefix-only IPv6 detection with strict IPv6 literal parsing, including single-compression validation, exact group counts, IPv4-embedded tails and validated ASCII interface scopes.
- Classify IPv6 link-local addresses using the actual `fe80::/10` prefix after successful parsing.
- Ensure endpoint candidate ordering, unspecified-address detection and `/64` network checks operate only on valid IP literals and never perform DNS lookups.
- Add regressions for hostnames passing the previous IPv4 heuristic, out-of-range octets, malformed IPv6 compression, invalid scopes, IPv4-mapped IPv6, and the `fe80::/10` boundary.
- Focused exact-source tests: 19 passed; deterministic property checks: 25,000 generated IPv4 literals, 25,000 generated IPv6 literals and 100,000 arbitrary strings without parser exceptions. Full Android Gradle build and real-vehicle behavior remain unverified.

### 简体中文
- 将宽松的点分字符串 IPv4 判断替换为严格四段十进制校验（每段 0..255）；拒绝 DNS 域名、非法数字段、有歧义的前导零形式及带 scope 的 IPv4。
- 将仅检查冒号的 IPv6 判断替换为严格字面量解析，校验唯一压缩段、准确组数、IPv4 嵌入尾段及合法 ASCII 网卡 scope。
- IPv6 链路本地判断改为在地址解析成功后按真实 `fe80::/10` 前缀判断。
- 端点候选排序、未指定地址判断及 `/64` 网络校验只接受合法 IP 字面量，不执行 DNS 查询。
- 新增域名误判、IPv4 越界、IPv6 多重压缩、非法 scope、IPv4-mapped IPv6 及 `fe80::/10` 边界回归测试。
- 精确源码聚焦测试 19 项通过；确定性属性检查覆盖 25,000 个 IPv4、25,000 个 IPv6 和 100,000 个任意字符串，未出现解析异常。完整 Android Gradle 编译及实车行为仍未验证。

Full changes / 完整变更: [v0.1.42-test.1...v0.1.43-test.1](https://github.com/1092679281/Android-/compare/v0.1.42-test.1...v0.1.43-test.1)


## [v0.1.42-test.1] - 2026-11-27

> R55 strict CSM TLV parsing for 0x4301 and 0x5703 endpoint data. This is parser hardening, not evidence of a vehicle connection fix.

### English
- Add a strict CSM TLV parser that rejects truncated headers, invalid lengths and truncated values instead of silently discarding malformed trailing bytes; preserve the existing permissive parser for unrelated compatibility paths.
- Use strict parsing for 0x4301 and nested wireless endpoint data, and for 0x5703 Wi-Fi credentials.
- Reject duplicate critical endpoint fields (wireless group, port, device identifier, public key, source version; SSID, passphrase, security type and channel). Preserve repeated wireless parameter 3 address entries used by existing fixtures.
- Refuse malformed 0x4301 endpoint handoff; ignore malformed late 0x4301 updates without invoking the endpoint callback.
- Replace raw 0x4301 hex dumps and wireless-value hex logs with ID/length-only summaries; fingerprint device identifiers and public keys so SSIDs, Wi-Fi passwords and raw identity values do not enter diagnostic logs.
- Add regression tests for 1–3 byte trailing fragments, invalid/overrun lengths, duplicate critical fields, repeated address fields, malformed nested wireless groups, late endpoint handoff and credential-log redaction.
- Focused exact-source parser tests and fuzz checks are recorded separately. Full Android Gradle build, APK packaging and real-vehicle behavior remain unverified.

### 简体中文
- 新增严格 CSM TLV 解析器：遇到不完整头部、非法长度或值越界时拒绝整组参数，不再静默丢弃尾部异常字节；旧宽松解析器保留给未迁移的兼容路径。
- `0x4301` 及其嵌套无线端点参数、`0x5703` Wi-Fi 凭据改用严格解析。
- 拒绝关键端点字段重复（无线组、端口、设备标识、公钥、版本；SSID、密码、安全类型、信道）；保留现有协议夹具中允许重复的无线参数 3 地址字段。
- 畸形 `0x4301` 不得交付端点；保活期间晚到的畸形 `0x4301` 直接忽略，不触发端点更新回调。
- 删除 `0x4301` 原始十六进制转储及无线组字段值日志，改为只记录参数 ID/长度；设备标识和公钥改为指纹，避免 SSID、Wi-Fi 密码及原始身份值进入诊断日志。
- 新增尾部 1～3 字节、非法/越界长度、关键字段重复、重复地址字段、嵌套无线组异常、晚到端点交付及凭据日志脱敏回归测试。
- 精确源码解析器测试及模糊输入结果另行记录。完整 Android Gradle 编译、APK 打包及实车行为仍未验证。

Full changes / 完整变更: [v0.1.41-test.1...v0.1.42-test.1](https://github.com/1092679281/Android-/compare/v0.1.41-test.1...v0.1.42-test.1)

## [v0.1.41-test.1] - 2026-11-26

> R54 strict iAP2 synchronization-table validation and MFi TLV structure checks. This does not implement MFi cryptographic verification or claim to fix E2LB vehicle startup.

### English
- Validate every initial and renegotiation SYN/SYN-ACK with the same rules: exact control flags, session 0, complete descriptor alignment, one control session, unique non-zero session IDs, supported kinds/versions, valid send window and minimum frame length.
- Reject malformed synchronization payloads before adopting a peer session table or replying with SYN-ACK; malformed peer data no longer advances the initial handshake.
- Validate the complete MFi 0xAA01 certificate and 0xAA03 response parameter streams; require exactly one non-empty parameter 0 and reject truncated, duplicate, missing or malformed TLVs.
- Abort the MFi compatibility signal on malformed certificate/response structure. A structurally present signature is still explicitly unverified cryptographically.
- Add exact-source regression tests for malformed initial SYN, unexpected SYN control/session fields, synchronization-table invariants, and MFi TLV edge cases.
- Validation: 58 focused Kotlin/JVM tests passed with kotlinc 1.9.0; `git diff --check` passed. Full Android Gradle gate, APK packaging and real-vehicle tests remain blocked/unverified.

### 简体中文
- 初始 SYN 与后续重新协商 SYN/SYN-ACK 统一执行严格校验：控制位必须准确、会话 ID 必须为 0、会话描述符长度必须完整、恰好一个控制会话、会话 ID 不重复且非零、类型/版本合法、发送窗口和最小帧长有效。
- 异常同步包在采纳会话表或回显 SYN-ACK 前即被拒绝，不再让畸形会话表推进初始握手。
- 完整校验 MFi 0xAA01 证书响应和 0xAA03 挑战响应的 TLV 参数流；参数 0 必须且只能出现一次、内容非空，截断、重复、缺失或长度错误均拒绝。
- MFi 证书/签名结构异常时中止 0xAA05 兼容信号。结构完整不等于证书链或签名已通过密码学验证。
- 新增初始 SYN、控制位/会话 ID、会话表不变量及 MFi TLV 边界回归测试。
- 验证：kotlinc 1.9.0 下 58 项聚焦 Kotlin/JVM 测试通过，`git diff --check` 通过；完整 Android Gradle 门禁、APK 打包和实车验证仍未完成。

Full changes / 完整变更: [v0.1.40-test.1...v0.1.41-test.1](https://github.com/wangxso/mcarplay/compare/v0.1.40-test.1...v0.1.41-test.1)

## [v0.1.40-test.1] - 2026-11-26

> R53 bounded retry for transient receiver-store I/O. Corrupt or invalid configuration remains fail-closed; this does not claim to fix E2LB startup.

### English
- Retry transient `IOException` while loading or first-writing the private receiver configuration store, with a maximum of three attempts and bounded 100/250 ms backoff.
- Do not retry malformed JSON, schema mismatch, invalid secret length, validation failures, or interrupted operations.
- Expose the number of storage retries in the redacted receiver-detection summary.
- Add exact-source tests for transient recovery, bounded exhaustion, malformed-store fail-fast, and interruption handling.
- Full Android Gradle build and E2LB real-vehicle behavior remain unverified.

### 简体中文
- 本机接收端配置存储读取或首次写入遇到临时 `IOException` 时，最多重试三次，退避间隔为 100/250 毫秒。
- JSON 损坏、schema 不匹配、密钥长度错误、数据校验失败及线程中断均不重试，继续安全失败。
- 在脱敏的接收端诊断摘要中记录本次存储初始化重试次数。
- 新增临时 I/O 恢复、重试上限、损坏配置快速失败和中断处理测试。
- 完整 Android 编译与 E2LB 实车行为仍未验证。

## [v0.1.39-test.1] - 2026-11-26

> R52 bounded receiver-store readiness. This closes a cold-start race that could disable receiver-scoped experiment memory on the first Bluetooth attempt; it does not claim to fix the E2LB vehicle connection.

### English
- Start loading the private receiver configuration store from `Application.onCreate`, not only after the session controller is first ensured.
- Publish store readiness exactly once after both the persisted HMAC secret and environment fingerprint have loaded successfully (or initialization has failed).
- Bluetooth session workers may wait up to 1.5 seconds for readiness before creating a receiver observation; timeout/failure proceeds without a binding and never blocks indefinitely.
- Preserve receiver identity isolation: no empty-binding or raw-address fallback key is introduced.
- Add concurrent waiter, initialization-failure, timeout, interruption-preservation and one-shot completion tests.
- Full Android Gradle build and E2LB real-vehicle behavior remain unverified.

### 简体中文
- 将本机接收端配置存储初始化提前到 `Application.onCreate`，不再只依赖会话控制器首次初始化。
- 只有持久化 HMAC 密钥和环境指纹均加载完成（或明确初始化失败）后，才一次性发布存储就绪状态。
- 蓝牙会话工作线程在创建车机观察对象前最多等待 1.5 秒；超时或失败时安全地不使用持久化绑定，不会无限阻塞连接。
- 保留按车机隔离原则，不引入空绑定或原始地址回退键。
- 新增并发等待、初始化失败、超时、中断状态保留和一次性完成测试。
- 完整 Android 编译与 E2LB 实车行为仍未验证。

## [v0.1.38-test.1] - 2026-11-26

> R51 receiver-scoped E2LB fallback isolation. This prevents missing receiver bindings from sharing persistent A/B state; it does not claim to fix the E2LB vehicle connection.

### English
- Persist the E2LB 0x4300 SINGLE_GROUP fallback only when the receiver has a validated, stable app-private HMAC binding.
- Do not read or write per-receiver fallback state when the receiver configuration store is not ready or the binding is missing/malformed; keep the explicitly selected wire shape for the current attempt.
- Validate persisted E2LB fingerprint keys before using them as SharedPreferences keys.
- Add regression tests for missing, malformed, and distinct receiver bindings.
- Validation: 10 focused `ReceiverFingerprint` / E2LB fallback-policy test methods and 1 SharedPreferences persistence/reset harness check passed; `git diff --check` passed. The Gradle gate could not start because `services.gradle.org` DNS resolution failed; no Android SDK is configured.
- Full Android build and real-vehicle behavior remain unverified.

### 简体中文
- 只有取得经过格式校验的本机 HMAC 接收端实例绑定，才持久化 E2LB 0x4300 的 SINGLE_GROUP 自动回退。
- 接收端配置存储尚未就绪、绑定缺失或格式错误时，不读取或写入按车机隔离的回退状态；本轮仍遵循用户明确选择的报文形态。
- 使用 SharedPreferences 前校验 E2LB 指纹键格式。
- 新增接收端绑定缺失、畸形及不同实例隔离的回归测试。
- 完整 Android 编译与实车行为仍未验证。

## [v0.1.37-test.1] - 2026-11-26

> R50 E2LB 0x4300 A/B recovery candidate. The automatic fallback is triggered only by a written DUAL_GROUP request followed by a peer-initiated iAP2 restart before 0x4301; it does not prove causation or claim a vehicle fix.

### English
- Separate peer ACK-only frames from peer payload frames in 0x4300 startup diagnostics.
- Distinguish not-transmitted, local-write-incomplete, transport-ACKed-without-0x4301, ACK-only activity, payload activity, and peer-link termination.
- When an explicitly enabled E2LB DUAL_GROUP request was locally written and the receiver then restarts iAP2 before 0x4301, remember a receiver-fingerprint-scoped SINGLE_GROUP fallback for the next attempt.
- A manual change of the DUAL_GROUP setting clears the remembered fallback and starts a fresh A/B experiment. No other receiver is affected.
- Preserve wire format, MFi behavior, and retransmission policy; real-vehicle outcome remains unverified.

### 简体中文
- 在 0x4300 启动诊断中分开统计车机纯 ACK 帧与带载荷数据帧。
- 分别识别未发送、本地写入未完成、仅链路 ACK、仅 ACK 活动、数据活动及对端链路结束。
- 对明确启用 DUAL_GROUP 的 E2LB，如果 0x4300 已完成本地写入，随后车机在 0x4301 前主动重启 iAP2，则按车机指纹记住下一轮使用 SINGLE_GROUP。
- 用户手动切换 DUAL_GROUP 开关会清除自动回退记录，重新开始 A/B 实验；不影响其它车机。
- 不改变报文格式、MFi 行为或重传策略；实车结果仍待验证。

## [v0.1.36-test.1] - 2026-11-26

> R49 identity-boundary hardening candidate. No E2LB/iAP2 connection fix claimed.

- Treat missing, malformed, or mismatched Pair-Verify receiver identity fields as untrusted identity failures; stop retry/fallback paths.
- Validate receiver identifiers as bounded, strict UTF-8 without control characters; log only a stable SHA-256 fingerprint.
- Add regression cases for malformed Pair-Verify M2 fields, identity mismatch, malformed UTF-8, and log injection.
- 将 Pair-Verify 缺失、畸形或不匹配的接收端身份统一视为不可信身份，停止重试及降级路径。
- 对接收端标识进行长度、严格 UTF-8 和控制字符校验；日志只输出 SHA-256 指纹，避免原始标识泄露及日志注入。
- 增加 Pair-Verify M2 畸形字段、身份不匹配、非法 UTF-8 和日志注入回归测试。

## [v0.1.35-test.1] - 2026-11-26

> R48 hardening candidate. AirPlay identity verification now fails closed without a verified receiver key; no E2LB vehicle fix claimed.

- Require an authenticated receiver identity from pair-setup M6 before first pair-verify; reject unpinned 403 fallback and missing/invalid static keys.
- Do not mark pair-setup complete when M6 lacks a valid encrypted receiver identity.
- Ignore stale video-success callbacks when clearing per-receiver automatic reconnect failures.
- pair-verify 首次验证必须取得并校验 M6 接收端身份；缺失/无效公钥或无本地信任的 403 降级一律失败关闭。
- M6 未返回有效加密身份时不再报告配对完成；旧连接迟到的视频回调不得清除新一轮熔断计数。

Release notes are listed newest first. English is followed by Simplified Chinese.
Test releases are experimental and do not establish real-vehicle compatibility.

## [v0.1.34-test.1] - 2026-11-26

> R47 experimental candidate. No verified E2LB connection fix; Android and vehicle gates remain open.

- Reject late RFCOMM registration after listener retirement; serialize explicit stop/start.
- Retain failed network-unbind cleanup and reject verified network handoff when callback registration fails.
- Bound Ctrl client admission and close active sockets on stop; freeze terminal diagnostic timestamps.
- 停止监听后拒绝旧监听实例登记；Wi-Fi 解绑失败保留清理状态，监听注册失败不报告入网成功。
- 限制 Ctrl 接入并发、停止时关闭连接，冻结已结束会话诊断时间。实车握手仍待验证。

## [v0.1.33-test.1] - 2026-11-26

> R46 candidate; no verified vehicle connection fix.

- Distinguish RFCOMM, iAP2 and CarPlay startup; scope milestones to the originating attempt.
- 区分蓝牙、iAP2 与 CarPlay 启动，连接里程碑绑定原轮次；不将未验证认证表述为成功。

## [v0.1.32-test.1] - 2026-11-26

> R45 experimental candidate based on verified R44 source. No real-vehicle fix claimed.

### English
- Preserve E2LB transport write, cumulative ACK and termination evidence separately.
- Recheck live E2LB link before endpoint handoff and clarify reconnect logs.
- Preserve wire format and authentication policy; vehicle compatibility remains unverified.

### 简体中文
- 分开记录 E2LB 启动的本地写入、累计 ACK 和链路终止证据。
- E2LB 端点交付前复查链路存活，修正重连日志。
- 保留报文格式及认证策略；实车连接尚未验证。

## [v0.1.31-test.1] - 2026-11-25

> R44 — opt-in compact call notification status candidate.

### English
- On Android 14 or later, show an identity-free incoming or ongoing call indicator from explicitly classified default-dialer notifications in the existing rail.
- Require separate consent and an active shell; clear on disconnect or notification removal. Preserve video recovery warning priority.
- No caller details, call controls, new telephony permissions or independent audio routing are implemented.

### 简体中文
- Android 14 及以上，在车机侧栏显示默认拨号器明确标注的来电或通话中状态，不读取来电人信息。
- 单独授权且车机界面活动时才启用，断开或撤销通知时清除，优先保留画面恢复提示。
- 未实现来电人详情、接听挂断、新电话权限或独立通话音频路由。

## [v0.1.30-test.1] - 2026-11-25

> R43 — opt-in navigation notification card candidate.

### English
- Display real ongoing navigation notifications from a restricted map-app allowlist in existing letterbox space, only after explicit opt-in.
- Clear on disable, disconnect or removal; no route inference, storage, logging or new network requests.
- Preserve source recovery indicators and original video geometry; independent map routing remains unavailable.

### 简体中文
- 用户单独开启后，在原导航留白区显示受限地图应用的持续导航通知真实文字。
- 关闭、断开或通知撤销时清除，不推断路线、不持久化、不写日志或新增联网请求。
- 保留源恢复提示和原视频几何，尚不具备独立地图路线引擎。

## [v0.1.29-test.1] - 2026-11-25

> R42 — projected navigation source status candidate.

### English
- Distinguish a quiet source image from an explicitly detected input gap; wait for a post-gap decoded timestamp before reporting recovery.
- Show a passive navigation-source card in available letterbox space, without shrinking the video or overlapping controls.
- Retain the existing CarWith source, original touch geometry, dynamic pacing and theme; no independent navigation data is claimed.

### 简体中文
- 区分静止画面和已检测到的输入断流，等待断流后的解码时间戳再解除恢复状态。
- 在可用留白区域显示导航源状态卡，不缩小视频或覆盖控制区。
- 保留 CarWith 源、原触控坐标、动态调度及主题；不声称具备独立导航数据。

## [v0.1.28-test.1] - 2026-11-25

> R41 — projected appearance and media lifecycle candidate.

### English
- Follow the phone's system light/dark configuration, with clock fallback only when unavailable.
- Unregister departed media sessions and invalidate old artwork requests on disconnect or selection changes.
- Bound artwork transfer, decode size and queued requests; retain readable UI and existing video pacing.

### 简体中文
- 车机玻璃主题跟随手机系统浅色／深色配置，仅在无法读取时使用本地时钟兜底。
- 注销已退出媒体会话的回调，断开或切换歌曲时使旧封面请求失效。
- 限制封面传输、解码尺寸和排队请求，保留清晰界面和原有视频调度。

## [v0.1.27-test.1] - 2026-11-25

> R40 — media-aware projected shell candidate; real-vehicle validation pending.

### English
- Apply a bounded album-art accent to the music wallpaper, preserving sharp text and navigation video.
- Disable unsupported media controls and skip them in rotary focus; recheck the actual player capability before dispatch.
- Hide revoked media data and describe source inactivity without asserting a network failure.
- Extrapolate progress from the provider monotonic timestamp rather than the polling clock.

### 简体中文
- 音乐界面从真实专辑封面提取受限背景色，不改变地图及文字像素。
- 不支持的媒体按钮置灰并跳过旋钮焦点，执行前重新检查真实播放器能力。
- 权限失效后隐藏媒体数据，源画面静止不误报断网。
- 按播放器真实单调时钟锚点推算进度，避免轮询导致回跳。

## [v0.1.26-test.1] - 2026-11-25

> R39 — projection input generation and playback presentation candidate.

### English
- Bind submitted UI metadata to its render generation, rejecting obsolete frames after ownership or geometry changes.
- Use the same input confirmation for full-content projection; preserve unique microsecond PTS and resync local UI after invalidation.
- Add real media elapsed and duration labels with progress-only texture updates and unknown-data handling.

### 简体中文
- 绑定画面渲染代际，屏幕所有权或尺寸变化后旧帧不能重新开放触控。
- 全屏高清模式使用同一输入确认机制，保障微秒时间戳唯一并请求本地 UI 刷新。
- 增加真实播放时间与总时长，仅更新进度区域，未知数据不伪造。

## [v0.1.25-test.1] - 2026-11-25

> R38 — real phone status widgets; receiver and Android build validation pending.

### English
- Add a two-card glass widget layout with local clock/date, phone battery/charging status and current projection pacing target.
- Cache battery service reads for five seconds; invalid or unavailable readings remain unknown. Refresh pacing target independently.
- Separate widget invalidation from media metadata and follow phone time-zone changes.

### 简体中文
- 新增双卡片玻璃小组件：本地时钟日历、手机真实电量及充电状态、当前投屏调度目标。
- 电量服务五秒缓存，异常或不可用数据不伪造；投屏目标帧率独立更新。
- 小组件脏区与媒体元数据分离，跟随手机时区变化。

## [v0.1.24-test.1] - 2026-11-25

> R37 — local projection interaction candidate; hardware validation pending.

### English
- Add local page swipes, directional focus with GPU ring, and frame-confirmed selection.
- Cancel ambiguous multi-contact gestures instead of synthesizing taps or map gestures.
- Repair the R36 renderer formatting blocker without disabling lint.

### 简体中文
- 新增本地页面滑动切换、旋钮方向焦点及 GPU 描边，确认操作须等待对应画面发送。
- 多指状态不明确时取消本地手势，不误触地图或音乐按钮。
- 修复 R36 渲染器格式检查阻塞，保留严格检查。

## [v0.1.23-test.1] - 2026-11-25

> R36 — projected glass material and interaction candidate; no Android/receiver validation.

### English
- Separate the wallpaper and premultiplied UI; sample the wallpaper in GLES with bounded blur, edge refraction and highlights.
- Add GPU-only press feedback and time-based page reveal without moving hit targets or blurring live navigation.
- Refine app icons and local clock/calendar layout; keep truthful source and media status.

### 简体中文
- 壁纸与文字图标分层，GLES 壁纸采样模糊、边缘折射及高光。
- 新增按压反馈和基于时间的页面渐显，不移动触控目标，不模糊实时导航。
- 优化应用图标和时钟日历布局，保留真实媒体及源状态。

## [v0.1.22-test.1] - 2026-11-25

> R35 — experimental projected shell; not receiver/GPU validated.

### English
- Interactive projected dashboard, home, navigation feed, music and local clock/date widgets; shared page and touch geometry.
- Local-time light/dark palette, translucent wallpaper cards and a short GPU brightness transition; not optical refraction.
- Independent local UI refresh while a previously established source is idle, with an idle indicator and screen ownership gate.
- Target the rendered Android media session only, without forwarding card actions to another player.

### 简体中文
- 新增车机仪表盘、主页、导航源画面、音乐及本地时钟日历组件，统一触控布局。
- 本地时段昼夜主题、半透明卡片及短暂 GPU 亮度过渡，非真实折射。
- 已出画后源视频静止仍可更新本地界面，显示未更新状态并保留主屏仲裁。
- 媒体卡片仅操作对应 Android 媒体会话，不跨播放器回退。

## [v0.1.21-test.1] - 2026-11-25

> R34 — runtime projection quality candidate; no physical receiver validation.
> R34 动态投屏性能候选版，尚未实车验收。

### English
- Phase-aligned frame scheduling, source queue age expiry and IDR chain recovery.
- Thermal and congestion-aware GPU pacing and encoder bitrate limits; gradual recovery.
- Independent encoder lifecycle per configuration tier and blocked video socket watchdog.
- Optional full-screen source content with aspect-fit input mapping.

### 简体中文
- 修复帧率节拍漂移、队列帧龄及关键帧恢复。
- 温控、网络和 GPU 压力联动调节帧率及编码码率，条件恢复后分级提帧。
- 编码器阶梯独立释放，视频数据口写停滞安全退出。
- 新增可选全屏高清内容及一致触控映射。

## [v0.1.20-test.1] - 2026-11-25

> R33 — negotiated 60 FPS candidate; real receiver and codec performance unverified.

### English
- Remove the experimental GM E2LB 30 FPS hard cap; honor valid receiver limits and saved preference.
- Opt-in dashboard defaults to 60 FPS; unknown or malformed receiver capability falls back to 30 FPS.
- Allow up to 15 Mbps at 60 FPS, keep existing ABR; retry local encoder initialization once at 30 FPS if high rate is rejected.
- Display actual configured target separately from sent frame count; preferences take effect after reconnect.

### 简体中文
- 君越实验仪表盘优先协商 60 FPS，保留 30 FPS 回退；真实帧率仍需车机验证。

## [v0.1.19-test.1] - 2026-11-25

> R32 — projection recovery candidate; not device validated.

### English
- Guard dashboard source geometry; stop stale-layout output and touch after a source size change.
- Suppress dashboard on the next known-peer connection for ten minutes after a confirmed local pipeline fault; no persistent setting changes.
- Honor MediaCodec BufferInfo offset and size; avoid starting dashboard GL while the phone does not own the screen.

### 简体中文
- 君越投屏故障降级、尺寸变化保护、编码缓冲区边界校验；尚待实车验证。

## [v0.1.18-test.1] - 2026-11-25

> R31 — GM E2LB conservative projection candidate for the 2023 LaCrosse target. Not vehicle-validated.

### English
- Opt-in dashboard uses explicit receiver geometry, conservative 30 FPS maximum and up to 8 Mbps local encoding, no physical 6K assumption.
- Adapt media panel to wide displays, retain aspect-fit content and matching touch mapping; unsupported geometry keeps compatibility mode.

### 简体中文
- 君越目标车型适配：仅在 E2LB 自报身份及有效显示能力、开启实验仪表盘时应用保守视频参数。原连接协议不改动，仍需实车验证。

## [v0.1.17-test.1] - 2026-11-25

> R30 experimental projection performance candidate; not compiled or vehicle-validated locally.

### English
- Coalesce decoded dashboard frames to the negotiated FPS budget; refresh visible dashboard regions only when changed.
- Bound independent dashboard updates to two seconds after the last source frame; record source age, coalesced frames and texture uploads.
- Propagate dropped-input generations to the decoder and wait for a fresh IDR; terminate a fatal transcode stream rather than silently stall.
- Avoid requesting AVC level 4 when frame size/rate exceeds its limits; retain compatibility profile and bitrate policy.

### 简体中文
- 仪表盘输出节流、局部纹理更新、短时独立刷新及独立性能统计。
- 解码队列断流后等待关键帧，致命转码错误退出以供会话恢复。
- 避免超出 H.264 Level 4 规格时仍强制请求该等级，保留原兼容配置。
- 尚未完成 Android 编译、模拟器出画及实车帧率/画质验收。

## [v0.1.16-test.1] - 2026-11-25

> R29 — experimental receiver-side composition. Not Android-compiled or vehicle-validated.

### English
- Opt-in glass dashboard: decode CarWith video, compose a live viewport and real media metadata, then use the existing encoder and transport.
- Map touch to the source viewport; isolate media controls and preserve compatibility mode. No independent map provider, app launcher or Apple native renderer yet.

### 简体中文
- 实验性车机投屏仪表盘：实时内容、真实媒体信息、触控映射。默认关闭，暂未真机验证。

## [v0.1.15-test.1] - 2026-11-25

> R28 — UI review candidate; full Android compilation and device verification pending.

### English
- Harden dock geometry, animation interruption, window lifecycle, snackbar replacement and landscape overflow handling.
- Improve accessible tab labels, equal tab sizes and tint state restoration; keep retry actions usable.
- Include an independent CI build gate and an original-signer verification script. No protocol or media changes.

### 简体中文
- 加固导航重排、动画中断、弹窗生命周期、提示消息替换与横屏溢出处理。
- 改善标签无障碍语义、等高布局和着色恢复；保留弹窗重试能力。
- 新增独立 CI 构建验证及原签名脚本；未修改连接协议及媒体模块，待 Android 编译与真机验证。

## [v0.1.14-test.1] - 2026-11-25

> R27 — iOS 27-inspired Android UI refresh; not an Apple implementation. Source-only, pending Android build/device verification.

### English
- Introduce a floating glass-style dock with animated selection and adjustable tint; preserve navigation destinations.
- Refresh shared palettes, rounded surfaces, typography, switches, dialog transitions, and press/expand feedback.
- Keep R26 connection, media and protocol code unchanged.

### 简体中文
- 新增悬浮玻璃风格导航、选中胶囊滑动动画及着色调节，原有三个页面入口保留。
- 更新浅深色令牌、圆角、字体层级、开关、弹窗及按压/展开动效。
- 保持 R26 连接、媒体和协议源码不变；本次仅源码静态验证，待编译及真机验证。

## [v0.1.13-test.1] - 2026-11-25

> Lifecycle hardening; experimental E2LB connection remains unverified.
> 连接生命周期加固；E2LB 实车仍未验证。

### English
- Reject stale Wi-Fi prompt claims and late UI deliveries; use monotonic wait budgets.
- Bind pending endpoint observation to the originating connection and live control link.
- Stop interrupted bootstrap waits without training authentication parameters on cancellation.

### 简体中文
- 拒绝过期 Wi-Fi 弹窗请求和迟到的 UI 投递，采用单调时钟等待预算。
- 空端点观察绑定原连接与存活的控制链路。
- 中断启动等待时及时退出，不将取消写成认证参数试探失败。

## [v0.1.12-test.1] - 2026-11-25

> Experimental receiver-specific transport hardening; no confirmed E2LB connection fix.
> 接收端专项传输加固实验，尚未证实 E2LB 连接成功。

### English
- Limit reliable bursts conservatively on identified E2LB receivers, without changing the advertised negotiation values.
- Permit at most two rate-limited replies to consecutive startup DETECT markers while the observed startup packet is unconfirmed; no SYN or authentication replay.
- Validate restart SYN structure, bound control queues and retire pending controls on transport close.

### 简体中文
- E2LB 专项保守限流，不改变协商声明值。
- 启动消息未确认时，连续 DETECT 最多限频应答两次；不主动重发 SYN 或认证消息。
- 校验重协商 SYN 结构，限制控制队列容量，关闭链路时清理积压控制消息。

## [v0.1.11-test.1] - 2026-11-25

> Experimental candidate; no confirmed E2LB connection fix.
> 实验候选版，E2LB 连接尚未证实修复。

### English
- Observe the actual availability packet's cumulative ACK, without changing the message or retransmission policy.
- Stop an E2LB detect-only startup before speculative endpoint discovery.
- Preserve matching partial DETECT markers and distinguish closed links from timeouts.

### 简体中文
- 跟踪启动消息的实际累计 ACK，不改变报文和重传策略。
- E2LB 仅收到探测信号时停止本轮，不进入无依据的端点发现。
- 保留匹配的分片探测标记，区分断链和超时。

## [v0.1.10-test.1] - 2026-11-24

> Experimental candidate; full Android CI and vehicle validation pending.
> 实验候选版，完整 Android CI 与实车验证尚未完成。

### English
- Reject incomplete ctrl requests and obsolete invitation callbacks.
- Scope invitation waiting and retries to the current connection.
- Keep unverified authentication evidence distinct from actual verification.

### 简体中文
- 拒绝不完整的 ctrl 请求与过期邀请回调。
- 将邀请等待和重连限制在当前会话。
- 保持未验证认证证据与真实验证结果的区别。

## [v0.1.9-test.1] - 2026-11-24

> Experimental signing migration; not vehicle-validated.
> 实验签名迁移版，尚未实车验证。

### English
- Correct iAP2 ACK validation, early message handling and endpoint provenance.
- Configure the project update repository. E2LB connection remains unverified.

### 简体中文
- 修正 iAP2 ACK 验证、提前消息处理及端点来源判断。
- 配置项目更新仓库，E2LB 连接仍待实车验证。

## [v0.1.7-test.1] - 2026-11-13

> Experimental prerelease on top of v0.1.6: CarPlay re-entry audio/input recovery, reconnect Wi-Fi handoff and iAP2 renegotiation fixes, an automatic-reconnect circuit breaker, a notification-access diagnostics entry, and a Mercedes-Benz receiver single-RECORD/audio-selection fix. None of it has been tried on a vehicle, and the four-receiver regression (DiPlay, WinPlay, macplay, Chery Arrizo 8) has not been run for this build. Issue #51 (CarWith not launched, second connection black screen, return-to-car no response on a DiPlay setup), #26 (Chery Tiggo 8 no response) and #55 (Mercedes duplicate RECORD teardown, owner-reported) remain open. This does not establish real-vehicle compatibility.
> 在 v0.1.6 之上的实验性预发布：汇总重进 CarPlay 后的音频/输入恢复、重连 Wi-Fi 交接与 iAP2 重新协商修复、自动重连断路器，诊断页的通知使用权入口，以及奔驰接收端的单次 RECORD / 音频选择修复。以上均未上车验证，本构建也未跑 DiPlay、WinPlay、macplay、奇瑞艾瑞泽 8 的四接收端回归。Issue #51（DiPlay 组合下 CarWith 不自动拉起、第二次连接黑屏、返回车机无反应）、#26（瑞虎 8 无反应）与 #55（奔驰重复 RECORD 后拆链，车主报告）仍开放。不代表实车兼容。

### English
- **Re-entry after the head unit returns to its own UI:** requesting the CarPlay UI again now retakes resources symmetrically with the return path. A session with audio retakes the main screen and main audio; a video-only session retakes the main screen only. After the screen stream is rebuilt, `RECORD` is sent again so the Arrizo 8 single-RECORD policy does not block the new stream. One `0.1.6-debug` observation (2026-11-06) showed audio ownership reported back to the phone, `RECORD` completing and touch `+2` within 3 s; this build has not been retested on that car.
- **Reconnect Wi-Fi handoff and iAP2 renegotiation:** receiver endpoints now carry their provenance (complete credentials, known SSID only, verified current network, or no information). Only complete credentials — or a cached target plus SSID match — join automatically; an SSID-only endpoint goes through current-network verification, user confirmation or manual system join and no longer creates an open hotspot. Bluetooth link loss aborts the join stage, and an AirPlay TCP failure is recorded as `AIRPLAY_CONNECT_FAILED` instead of a pairing-authentication rejection. On the normal iAP2 link, an already adopted SYN is answered with an idempotent SYN|ACK replay; a different SYN terminates the old link and triggers a bounded rebuild. Offline and emulator checks only.
- **Automatic-reconnect circuit breaker:** per target Bluetooth address, three fast failures (a round ending within 60 s without sending a video frame) within five minutes pause automatic reconnects for three minutes. A manual connect or stop, the first sent video frame, or a healthy session clears the state, which is persisted across process restarts; the home card shows "Auto-connect paused" with the remaining time. A 2026-11-12 BMW MGU-86 report showed four connection rounds in about two minutes; the thresholds are not vehicle-tested.
- **Notification-access entry:** the diagnostics tab shows whether notification access is granted and opens the system notification-listener settings (detail page first, list page as fallback), making the existing `CARWITH_ENTRY_STATUS_UNKNOWN` advice actionable when Shizuku is not running. The settings fallback was not exercised on HyperOS.
- **Mercedes-Benz single RECORD and preserved audio choice:** receivers reporting `MB_D-PP-3`/`MB_D-PP-4` with AirPlay `320.17.7` now join the single-RECORD policy, so no second `RECORD` is sent after audio SETUP. Issue #55 (2023 S-Class, owner-reported `0.1.6` report) showed the second RECORD followed by screen-port EOF/reset within 16–559 ms, while video-only sessions with one RECORD stayed up for about 45 s. Automatic Bluetooth reconnect no longer overwrites a user's video-only choice while a session is running, and audio teardown attribution keeps the measured interval (milliseconds below 10 s, one decimal above); only an 8–12 s interval is labeled as the ~10 s watchdog. Owner-reported only, not retested on the vehicle.
- **Also:** DiPlay 0.2.22 `/feedback` 500 fixed by moving AirPlay timing to the NTP epoch; auto-play now presses the CarWith media-start hard key instead of injecting touch; an RTSP pending-response crash on disconnect was fixed; Android 14+ Wi-Fi low latency can be forced through Shizuku; audio channel startup is single-flight.
- **Known issues:** #51, #26 and #55 remain open. The Arrizo 8 re-entry report from 0.1.6 has not been re-verified on this build; the touch and audio evidence above comes from one `0.1.6-debug` run, not from this preview. The Mercedes fix still needs the owner's clean-CarWith retest (video-only 60 s, audio at start, audio enabled mid-session, automatic reconnect).
- **Not validated:** no four-receiver regression; no device run for the reconnect/iAP2 changes, the circuit breaker, the notification-access entry or the Mercedes RECORD/audio changes; no physical-device test of Android 14+ lock-screen low latency; the auto-play full round, steering-wheel/focus matrix and CarWith microphone uplink remain unverified. Build and unit tests are not vehicle compatibility.
- **Validation:** 1050 standard JVM tests and 25 remote bridge tests, 87 Python tool tests and 20 Node debug-bridge tests, plus `spotlessCheck`, `lintStandardDebug`, `lintStandardRelease` and `assembleStandardDebug`, passed locally; no device or vehicle was used. The signed tag workflow additionally builds `assembleStandardRelease`.

### 简体中文
- **车机返回原车界面后重进 CarPlay：** 再次请求 CarPlay 界面时，按与「返回车机」对称的路径拿回资源。带音频的会话同时拿回主屏与主音频；仅视频的会话只拿回主屏。屏幕流重建后强制重发 `RECORD`，避免艾瑞泽 8 的单次 RECORD 策略挡住新流。2026-11-06 的一次 `0.1.6-debug` 观察显示主音频归手机、`RECORD` 完成、3 秒内触控 `+2`；本构建未在该车上复测。
- **重连 Wi-Fi 交接与 iAP2 重新协商：** 接收端端点携带来源标记（完整凭据、仅已知 SSID、已验证当前网络、无信息）。只有完整凭据，或目标实例与 SSID 均命中缓存时才自动入网；仅有 SSID 时走当前网络核对、用户确认或系统 WLAN 手动加入，不再合成开放热点。蓝牙链路断开即中止入网阶段；AirPlay TCP 失败记为 `AIRPLAY_CONNECT_FAILED`，不再当成配对认证拒绝。普通 iAP2 链路对已采纳的 SYN 幂等回放 SYN|ACK；不同序号或会话表的新 SYN 会终止旧链路并有界重建。仅有离线和模拟器检查。
- **自动重连断路器：** 按目标蓝牙地址统计，5 分钟内出现 3 次快速失败（一轮在 60 秒内结束且未发出视频帧）后暂停自动重连 3 分钟。手动连接或停止、首帧发出、会话健康都会清除状态；状态跨进程重启保留；首页卡片显示「自动连接已暂停」和剩余时间。2026-11-12 的一份 BMW MGU-86 报告显示约两分钟内连接四轮；阈值未在实车校准。
- **通知使用权入口：** 诊断页显示通知使用权是否已授权，并可打开系统通知监听设置（先详情页、失败回退列表页），让 Shizuku 未运行时的 `CARWITH_ENTRY_STATUS_UNKNOWN` 建议可操作。设置页回退未在 HyperOS 上验证。
- **奔驰接收端单次 RECORD 与音频选择保留：** 自报 `MB_D-PP-3`/`MB_D-PP-4`、AirPlay `320.17.7` 的接收端纳入单次 RECORD 策略，音频 SETUP 后不再补发第二条 `RECORD`。Issue #55（2023 款 S 级，车主提供的 `0.1.6` 支持包）显示第二条 RECORD 之后 16–559 ms 内屏幕数据口 EOF/reset，而仅视频、只发一次 RECORD 的会话可稳定约 45 秒。蓝牙自动回连不再在会话运行中覆盖车主选择的「仅视频」，音频拆链归因保留真实间隔（10 秒以下按毫秒、以上保留一位小数），只有 8–12 秒才标记为 ~10 秒看门狗。仅车主报告，未在该车上复测。
- **其他：** DiPlay 0.2.22 的 `/feedback` 500 通过把 AirPlay 时间戳改到 NTP 纪元修复；上车自动播放改用 CarWith「媒体开始」硬按键，不再注入触摸；修复断链时 RTSP 待处理响应并发遍历导致的崩溃；Android 14+ 可通过 Shizuku 强制 Wi-Fi 低延迟；音频通道启动改为单飞。
- **已知缺陷：** #51、#26 与 #55 仍开放。0.1.6 记录的艾瑞泽 8 重进问题未在本构建复测；上述触控与音频证据来自一次 `0.1.6-debug` 运行，不属于本预览。奔驰修复仍需车主在干净的 CarWith 进程下复测（仅视频 60 秒、启动时开启声音、会话中开启声音、自动重连）。
- **未验证：** 未做四接收端回归；重连/iAP2 改动、断路器、通知使用权入口与奔驰 RECORD/音频改动均无设备验证；Android 14+ 真锁屏低延迟未在真机验证；自动播放完整一轮、方向盘/焦点矩阵与车机麦克风上行仍未验证。构建与单测通过不等于车辆兼容。
- **验证：** 1050 项 standard JVM 测试、25 项 remote 调试桥测试、87 项 Python 工具测试、20 项 Node debug-bridge 测试，以及 `spotlessCheck`、`lintStandardDebug`、`lintStandardRelease`、`assembleStandardDebug` 在本地通过；未使用设备或实车。签名的 tag 工作流还会构建 `assembleStandardRelease`。

Full changes / 完整变更: [v0.1.6...v0.1.7-test.1](https://github.com/wangxso/mcarplay/compare/v0.1.6...v0.1.7-test.1)

## [v0.1.6] - 2026-11-06

> Stable release collecting the screen-ownership, main-audio arbitration, phone SDP recovery, CarWith entry-diagnostics and an auto-play music switch since v0.1.5-test.3. A user-reported DiPlay + Xiaomi 17 Pro Max run was without issues; that report did not record the build, component versions or which media items were checked. The screen and audio candidates were not tried in a vehicle, WinPlay and macplay regressions are still pending, and a Chery Arrizo 8 re-entry issue is under investigation (see Known issue). This does not establish real-vehicle compatibility.
> 正式版，汇总 v0.1.5-test.3 以来屏幕归属、主音频仲裁、手机端 SDP 恢复、CarWith 入口诊断与上车自动播放开关的改动。用户反馈小米 17 Pro Max + DiPlay 组合无问题；该反馈未记录构建版本、各组件版本与具体验证项。屏幕与音频两项候选尚未实车验证，WinPlay 与 macplay 的回归仍未进行；艾瑞泽 8 的重新进入问题在排查中（见「已知缺陷」），不代表实车兼容。

### English
- **Screen video while the head unit owns the main screen:** all frames, including IDRs, are dropped while CarPlay resource arbitration says the main screen belongs to (or is borrowed by) the head unit — the native UI or a reversing camera. The screen socket, CarWith, iAP2, audio and keepAlive stay up. After the screen returns, parameter sets are re-sent and output resumes from a fresh IDR; keyframe requests are retried once per second. `SCREEN_OUTPUT` events and `screenSuspended` in reports separate an intentional pause from a stalled stream. Borrow ownership is tracked explicitly, so a BORROW sent after a permanent TAKE is also bounded by `unborrowConstraint` and `requestUI` cannot steal a reversing camera. The transcode pipeline stops consuming frames while fully paused, and an unreadable ownership callback fails closed.
- **Main audio arbitration:** before audio SETUP, mcarplay reports `mainAudio` as controller (matching the iPhone ordering) and honors `takeConstraint` / `unborrowConstraint`. If the head unit holds or borrows main audio above user-initiated priority (for example a reversing prompt), no SETUP is sent and no format-failure memory is written; the path retries once after `changeModes` returns the resource. A refused claim is no longer reported as `AUDIO_UNAVAILABLE`, and the retry no longer holds the session lock across SETUP. The connection, dynamic-enable and retry paths share one start+RECORD helper.
- **Auto-play music switch:** Settings now has "Auto-play music on connect" (on by default). When off, play keys from the car during the first five seconds after CarWith starts are ignored, and music that starts playing on its own within 15 seconds is paused once. Music already playing before the connection is left alone, and later manual play from the car works normally. Recognising self-started playback needs notification access; without it only the key window applies.
- **Phone SDP lifecycle:** the two iAP2/CarPlay SDP-RFCOMM announcements are managed as a group; if either listener exits, the other is withdrawn, and the pair is re-published from the shared Bluetooth state while the user still wants a connection. User stop, a new round or another Bluetooth-off cancels the restore, which retries at most three times. UUIDs, iAP2/authentication, CHERY/RECORD and media policy are unchanged. HyperOS 3 (API 36) and HyperOS 4 (API 37) emulator runs covered registration, background return and Bluetooth-off recovery; API 33/35 runs were inconclusive.
- **CarWith entry diagnostics:** entry-stage diagnosis plus a notification probe record why the seven CarLife ports do not appear (entry not created, service not started, connection state reset) without root, and the support report carries the stage and probe result. The Arrizo 8 firmware/protocol report was turned into a regression matrix with synthetic iAP2 and diagnostic-timing tests; no new device acceptance.
- **Known issue — Arrizo 8 re-entry (reported 2026-11-06):** after the Chery Arrizo 8 head unit leaves CarPlay for its own UI and the user re-enters, audio and steering-wheel controls were reported dead. The attached 0.1.6-debug report ends with the head unit borrowing both the main screen and main audio and then the Wi-Fi/Bluetooth link dropping; it does not cover the re-entry itself. This is under investigation, not reproduced or fixed, and the screen-suspend/audio-arbitration paths remain unconfirmed on this car. The new auto-play switch is also not vehicle-tested.
- **Validation:** 899 JVM tests and 24 remote bridge tests, plus `spotlessCheck`, `lintStandardDebug` and `assembleStandardDebug`, passed locally; the debug APK reports `0.1.6-debug` (versionCode 1060000). Python and Node tests were not rerun, and no vehicle was used. The user-reported DiPlay + Xiaomi 17 Pro Max run did not record versions or covered media items. The signed tag workflow additionally runs `lintStandardRelease` and `assembleStandardRelease`.

### 简体中文
- **车机持有主屏时的屏幕视频：** CarPlay 资源仲裁判定主屏归车机或正被车机借用（原车界面、倒车影像）时，丢弃全部视频帧（包括 IDR）；屏幕流 socket、CarWith、iAP2、音频与 keepAlive 保持运行。主屏归还后重发参数集，等到新的 IDR 才恢复输出，关键帧请求每秒重试。报告里的 `SCREEN_OUTPUT` 事件与 `screenSuspended` 字段区分“主动暂停”和“传输停滞”。借用状态单独记录，因此永久 TAKE 之后的 BORROW 同样受 `unborrowConstraint` 约束，`requestUI` 不会抢走倒车画面。转码管线在完全暂停时停止吃帧；归属读取失败时按车机持有处理（fail-closed）。
- **主音频仲裁：** 音频 SETUP 前先把 `mainAudio` 报归手机（与 iPhone 时序一致），并遵守 `takeConstraint` / `unborrowConstraint`。车机以高于 userInitiated 的约束持有或借用主音频（如倒车提示音）时不发 SETUP，也不写入“格式不兼容”记忆；`changeModes` 归还后再重试一次。claim 被拒不再记为 `AUDIO_UNAVAILABLE`，重试也不再跨 SETUP 持有会话锁；连接、动态补启和重试三条路径共用同一个“启动音频并补 RECORD”的辅助函数。
- **上车自动播放音乐开关：** 设置新增「上车自动播放音乐」（默认开）。关闭后，CarWith 启动后的前 5 秒忽略车机发来的播放键，15 秒内若有音乐自行开始播放则暂停一次；连接前已在播放的音乐保持不变，之后在车机上手动播放正常。识别自行开始的播放需要通知使用权；未授权时只保留按键拦截窗口。
- **手机端 SDP 生命周期：** 两项 iAP2/CarPlay SDP-RFCOMM 公告成组管理，任一监听结束即撤销另一项；用户仍请求连接时，根据共享蓝牙状态重新发布。用户停止、新一轮连接或再次关闭蓝牙都会取消恢复，自动恢复最多三次。UUID、iAP2/认证、CHERY/RECORD 与媒体策略未改变。HyperOS 3（API 36）与 HyperOS 4（API 37）模拟器覆盖了注册、后台返回与蓝牙重开恢复；API 33/35 的结果不能算通过。
- **CarWith 入口诊断：** 新增入口阶段诊断与通知探测，在无 root 的情况下记录七个 CarLife 端口为何没有出现（入口未创建、服务未启动、连接状态被重置），支持报告会带上阶段与探测结果。艾瑞泽 8 的固件/协议报告转为回归矩阵，补充合成 iAP2 与诊断时序测试；没有新的设备验收。
- **已知缺陷 — 艾瑞泽 8 重新进入 CarPlay（2026-11-06 反馈）：** 奇瑞艾瑞泽 8 车机返回原车界面后重新进入 CarPlay，用户反馈声音与方向盘控制失效。随附的 0.1.6-debug 报告在车机借用主屏与主音频后、Wi-Fi/蓝牙链路断开处结束，没有覆盖重新进入后的时段；问题尚在排查，未复现、未修复，屏幕暂停与主音频仲裁路径也未在该车上确认。新增的上车自动播放开关同样未实车验证。
- **验证：** 899 项 JVM 测试、24 项 remote 调试桥测试，以及 `spotlessCheck`、`lintStandardDebug`、`assembleStandardDebug` 在本地通过；debug APK 为 `0.1.6-debug`（versionCode 1060000）。未重跑 Python 与 Node 测试，未使用实车。用户反馈的小米 17 Pro Max + DiPlay 组合未记录版本与具体验证项。签名的 tag 工作流还会运行 `lintStandardRelease` 与 `assembleStandardRelease`。

Full changes / 完整变更: [v0.1.5-test.3...v0.1.6](https://github.com/wangxso/mcarplay/compare/v0.1.5-test.3...v0.1.6)

## [v0.1.5-test.3] - 2026-11-05

> Experimental prerelease on top of v0.1.5-test.2: fixes the home-page vehicle profile dialog, which showed no choices in test.2. Everything else in test.2 is unchanged and still has not been tried in a vehicle; DiPlay, WinPlay, macplay and Chery Arrizo 8 regressions are still pending. This does not establish real-vehicle compatibility.
> 在 v0.1.5-test.2 之上的实验性预发布：修复首页「车型适配」对话框（test.2 里不显示任何选项）。test.2 的其余改动不变，仍未上车验证；DiPlay、WinPlay、macplay、艾瑞泽 8 的回归尚未进行，不代表实车兼容。

### English
- **Fix:** the home-page "Vehicle profile" dialog (v0.1.5-test.2) showed only its title and the OK button, so no profile could be picked and the Passat experiments, which need the Volkswagen profile, could not be enabled. The hint text now sits in the dialog title and the list of profiles is shown again. Checked on an emulator (HyperOS_3): all seven options appear, choosing Volkswagen updates the home row and is stored.
- Not covered: the Passat experiment row in Display settings and the strategies' effect at runtime were not exercised (no head unit on the emulator), and nothing here has been tried in a car. The test.2 notes on the manual vehicle profile, the Passat experiments and the CarWith "return to car" handler still apply.
- Validation: 839 JVM tests and 24 remote bridge tests, plus `spotlessCheck`, `lintStandardDebug` and `assembleStandardDebug`, passed locally. Python and Node tests were not rerun for this entry. The signed tag workflow additionally runs `lintStandardRelease` and `assembleStandardRelease`.

### 简体中文
- **修复：** 首页「车型适配」对话框（v0.1.5-test.2）只显示标题和「确定」，无法选择车型，需要「大众」车型的帕萨特实验也就无法开启。现在说明文字放在对话框标题里，车型列表重新显示。已在模拟器（HyperOS_3）上检查：七个选项都显示，选「大众」后首页一行更新并已保存。
- 未覆盖：显示设置里的帕萨特实验一行和各策略的实际效果没有测过（模拟器没有车机），也都没有上车验证。test.2 里关于手动车型适配、帕萨特实验和 CarWith「返回车机」的说明仍然适用。
- 验证：839 项 JVM 测试、24 项 remote 调试桥测试，以及 `spotlessCheck`、`lintStandardDebug`、`assembleStandardDebug` 在本地通过。本条目未重跑 Python 与 Node 测试。签名的 tag 工作流还会运行 `lintStandardRelease` 和 `assembleStandardRelease`。

Full changes / 完整变更: [v0.1.5-test.2...v0.1.5-test.3](https://github.com/wangxso/mcarplay/compare/v0.1.5-test.2...v0.1.5-test.3)

## [v0.1.5-test.2] - 2026-11-05

> Experimental prerelease on top of v0.1.5-test.1: a manual vehicle profile, three Passat experiment strategies and a first "return to car" handler. None of it has been tried in a vehicle; DiPlay, WinPlay, macplay and Chery Arrizo 8 regressions are still pending. This does not establish real-vehicle compatibility.
> 在 v0.1.5-test.1 之上的实验性预发布：手动车型适配、三个帕萨特实验策略和首版「返回车机」处理。均未上车验证；DiPlay、WinPlay、macplay、艾瑞泽 8 的回归尚未进行，不代表实车兼容。

### English
- **Manual vehicle profile:** the home page has a "Vehicle profile" row (Auto by default, Generic, Chery Arrizo 8, Volkswagen, WinPlay, DiPlay, Audi classic MIB3). The choice layers existing registered exceptions on top of the detected policy and shows as `manual.*` tags in the `COMPAT:` log; it applies from the next connection. Manual WinPlay and DiPlay skip the firmware checks of automatic detection. The choice persists, so set it back to Auto when you change receiver.
- **Passat "return to CarPlay" experiments:** Passat 2025 (`VW4211`) only sometimes re-enters CarPlay after returning to the native UI. Display settings gain a pick-one experiment (off by default) that runs only when the vehicle profile is set to Volkswagen: rebuild the screen stream once if the car shows no touch and asks for no key frame within 3 s; end the session after two such failures in a row; or never rebuild the screen stream on an icon tap. Logs use the `PASSAT:` prefix. The no-reaction check also holds when the user does not touch the screen, so it can misfire, "disconnect on fail" most of all. Try one at a time and record successes per attempts.
- **CarWith "return to car":** CarLife command `0x10021`, seen about 110 ms after tapping the button in a DiPlay (BYD) report, now hands the main screen and main audio back to the head unit via `modesChanged`; tapping the CarPlay icon can still retake them. The command's meaning is inferred from timing only. Do not treat the button as working until confirmed in a car.
- Validation: 839 JVM tests and 24 remote bridge tests, plus `spotlessCheck`, `lintStandardDebug` and `assembleStandardDebug`, passed locally. Python and Node tests were not rerun for this entry. The signed tag workflow additionally runs `lintStandardRelease` and `assembleStandardRelease`.

### 简体中文
- **手动车型适配：** 首页新增「车型适配」一行（默认自动，另有通用、奇瑞艾瑞泽 8、大众、WinPlay、DiPlay、奥迪经典 MIB3）。所选项在自动判定结果上叠加已登记的例外规则，`COMPAT:` 日志里显示为 `manual.*` 标签，下次连接生效。手动选 WinPlay、DiPlay 会跳过自动判定的固件核对。选择会保留，换接收端时请改回自动。
- **帕萨特「回主界面再进 CarPlay」实验：** 帕萨特 2025（`VW4211`）回原车主界面后再进 CarPlay 只是有概率成功。显示设置新增四选一实验（默认关），仅当车型适配选了「大众」时执行：拿回主屏 3 秒内车机无触控也无要帧则重建一次主屏流；连续两次无反应就结束本轮；或点图标时不重建主屏流。日志前缀 `PASSAT:`。「无反应」判据在用户没碰屏时也成立，可能误判，「失败断开」尤甚。请每次只选一个，记录成功次数/总次数。
- **CarWith「返回车机」：** DiPlay（比亚迪）报告里点按钮约 110 ms 后出现的 CarLife 命令 `0x10021`，现在会经 `modesChanged` 把主屏和主音频交还车机；之后点 CarPlay 图标仍可拿回。该命令含义仅凭时序推断。上车确认前不要认为按钮已可用。
- 验证：839 项 JVM 测试、24 项 remote 调试桥测试，以及 `spotlessCheck`、`lintStandardDebug`、`assembleStandardDebug` 在本地通过。本条目未重跑 Python 与 Node 测试。签名的 tag 工作流还会运行 `lintStandardRelease` 和 `assembleStandardRelease`。

Full changes / 完整变更: [v0.1.5-test.1...v0.1.5-test.2](https://github.com/wangxso/mcarplay/compare/v0.1.5-test.1...v0.1.5-test.2)

## [v0.1.5-test.1] - 2026-11-05

> Experimental prerelease collecting the phone UI redesign, layered connection progress and three connection fixes since v0.1.4. Checked only by unit tests, an emulator and one Xiaomi phone; DiPlay, WinPlay, macplay and Chery Arrizo 8 regressions are still pending. This does not establish real-vehicle compatibility.
> 实验性预发布，汇总 v0.1.4 以来的手机端界面重构、分层连接进度和三项连接修复。只做过单元测试、模拟器和一台小米手机检查；DiPlay、WinPlay、macplay、艾瑞泽 8 的回归尚未进行，不代表实车兼容。

### English
- **Phone UI redesign:** three tabs (Connect, Settings, Diagnostics), Apple-style tokens that follow the system light/dark mode, a status dot instead of the large car illustration on the home page, and transparent status and gesture bars. The diagnostics hint and export button appear only once a connection record exists.
- **Removed the CarDeck virtual-display desktop** (Dock, Grid, wallpaper and their settings), which the CarWith path never reached. The car display settings panel stays. HID arrow and knob keys are now only logged, because the CarWith stream carries no arrow keys.
- **Layered connection progress:** the main card shows a stepper over 16 phone-side milestones (iAP2, Wi-Fi, ctrl invite, AirPlay pairing, SETUP/RECORD, first frames) with the first missing step of the current layer. Support reports gain `STAGE_DURATIONS`, `MILESTONES` and `BLOCKED_AT` lines.
- Pairing: `MaxPeers` and `MaxTries` rejections, and an Authentication rejection of the re-registration pair-setup after the saved trust was refused, now end the 120 s pairing window at once with a hint instead of repeating the same failure. TLV `Backoff` waits 5 s.
- VW head units (model `VWxxxx`, such as ID7 `VW4131` and Passat 2025 `VW4211`): a ctrl invite while streaming now retires the session and reconnects to the same endpoint; invites within 15 s after a reconnect are ignored. Other receivers keep logging only. Not yet tested in a car.
- On an orderly disconnect, send one `0xEA01` StopEASession per started protocol (same parameters as `0xEA00`) before closing the Bluetooth link, so the head unit no longer has to time the EA sessions out. Not yet tested in a car.
- mDNS fallback: when no receiver is found, the head unit's hotspot gateway now prefers IPv4 default routes, drops unspecified addresses, and lists the other candidates in the log. Not yet tested in a car.
- Diagnostics: unhandled CarLife commands are logged with kind, length and field shape, to trace CarWith's "return to car" button. That button still does not hand the head-unit screen back.
- `remote` debug build only: export recent CarWith/CarLife system logs, service dumps and listener state, through Shizuku or `READ_LOGS`/`DUMP` granted over ADB; no root.
- Validation: 827 JVM tests, 24 remote bridge tests, 56 Python tests and 20 Node tests, plus `spotlessCheck`, `lintStandardDebug` and `assembleStandardDebug`, passed locally. The signed tag workflow additionally runs `lintStandardRelease` and `assembleStandardRelease`.

### 简体中文
- **手机端界面重构：** 改为「连接 / 设置 / 诊断」三标签，Apple 风格令牌并跟随系统浅/深色；首页用状态圆点取代大车图；状态栏与手势栏透明。诊断提示与导出按钮只在已有连接记录时出现。
- **移除 CarDeck 虚拟屏桌面**（Dock、Grid、壁纸及相关设置），现行 CarWith 路径无法到达它；「车机显示」设置面板保留。因 CarWith 码流不带方向键，HID 方向键/旋钮现在只记日志。
- **分层连接进度：** 主卡片用步骤条展示手机侧 16 个里程碑（iAP2、Wi-Fi、ctrl 邀请、AirPlay 配对、SETUP/RECORD、首帧），并标出当前层缺失的第一步。诊断报告新增 `STAGE_DURATIONS`、`MILESTONES`、`BLOCKED_AT` 行。
- 配对：`MaxPeers`、`MaxTries` 拒绝，以及已保存信任被拒后重新注册 pair-setup 收到的 Authentication 拒绝，现在会立即结束 120 秒配对窗口并给出提示，不再重复同一失败；TLV `Backoff` 等待 5 秒。
- 大众车机（型号 `VWxxxx`，如 ID7 `VW4131`、帕萨特 2025 `VW4211`）：推流中收到 ctrl 邀请时，退役当前会话并重连同一地址；重连后 15 秒内的邀请忽略。其他车机仍只记日志。尚未上车验证。
- 有序断开时，在关闭蓝牙链路前对每个已启动协议发送一次 `0xEA01` StopEASession（参数同 `0xEA00`），车机不必再等 EA 会话超时。尚未上车验证。
- mDNS 兜底：找不到接收端时，车机热点网关优先选 IPv4 默认路由，剔除未指定地址，并在日志里列出其余候选。尚未上车验证。
- 诊断：未识别的 CarLife 命令会记录 kind、长度和字段形状，用于追查 CarWith 的「返回车机」按钮；该按钮仍然无法把车机屏幕交还车机。
- 仅 `remote` 调试版：导出最近的 CarWith/CarLife 系统日志、服务转储和监听状态，通过 Shizuku 或 ADB 授予的 `READ_LOGS`/`DUMP`，无需 root。
- 验证：827 项 JVM 测试、24 项 remote 调试桥测试、58 项 Python 测试、20 项 Node 测试，以及 `spotlessCheck`、`lintStandardDebug`、`assembleStandardDebug` 在本地通过。签名的 tag 工作流还会运行 `lintStandardRelease` 和 `assembleStandardRelease`。

Full changes / 完整变更: [v0.1.4...v0.1.5-test.1](https://github.com/wangxso/mcarplay/compare/v0.1.4...v0.1.5-test.1)

## [v0.1.4] - 2026-11-04

> Stable release collecting the VW Passat 2025, Chery Arrizo 8, steering-key and Bluetooth auto-connect work since v0.1.3. Only WinPlay was regressed on the final build. The latest Passat and Arrizo 8 candidates, DiPlay and macplay were not retested on it, and the validated vehicle scope is still the manual Chery Arrizo 8 path of v0.1.3.
> 正式版，汇总 v0.1.3 以来大众帕萨特 2025、奇瑞艾瑞泽 8、方向盘按键与蓝牙自动连接的改动。最终构建只在 WinPlay 上回归；帕萨特与艾瑞泽 8 的最新候选、DiPlay 和 macplay 未在此构建上复测，已验证的实车范围仍是 v0.1.3 的奇瑞艾瑞泽 8 手动连接路径。

### English
- VW Passat 2025 (`VW4211`, AirPlay `320.17.3`): try head units whose SDP omits the iAP2 accessory service, keep iAP2 alive when the ctrl invite arrives before the Wi-Fi credentials, and count the invite and mDNS windows from confirmed advert visibility. Audio enabling now runs off the main thread. An earlier build showed picture and touch on this car on 2026-11-01; enabling audio there once reset the session.
- Manual disconnect: a manual stop sets a 30-second cooldown for that receiver, so the head unit's Bluetooth ACL can no longer restart the connection half a second later; tapping Connect overrides it. Screen and session TEARDOWN are sent in the background before Bluetooth and Wi-Fi are released, and a new start waits for the old cleanup.
- Pairing reuse: after a full pairing, the receiver identity is saved only once its signature and pair-verify succeed, and later connections go straight to pair-verify. Only an explicit authentication error clears that trust; EOF, HTTP 403 and busy responses keep it.
- Returning from the head unit's own screen: track real screen ownership. When the receiver took the screen mid-session, the next `requestUI` rebuilds only the screen stream (TEARDOWN, SETUP and RECORD for the same display) while CarWith, audio and the control session keep running. Transcoding is used only when the source and output sizes differ and the receiver keeps asking for key frames.
- Chery Arrizo 8: use a single 32-byte MFi challenge and the iPhone's request headers, wait for the head unit to connect back after fast outbound Bluetooth failures, send RECORD at most once per control connection on `CHERY / Tiggo / srcvers 320.17.7`, and stop heartbeats and new requests before an orderly teardown. A recorded run authenticated in about 0.5 s and showed picture about 12 s after tapping; the single-RECORD and shutdown changes have not been retested in the car.
- Steering-wheel media keys: bitmap and array HID reports are expanded from the descriptor and fire once per press, repeating every 1.5 s while held. Previous/next go to CarWith; other keys go to the active media session. On the Arrizo 8, each of eight presses fired once; whether the track actually changed was not confirmed.
- Lock screen: log screen off/on, unlock, Doze and battery-optimisation state during a session, and ask once before connecting when mcarplay is not exempt from battery optimisation.
- Bluetooth auto-connect: outbound probing now runs only while the head unit's ACL is connected, for 3 minutes after a Connect tap or an ACL auto-start, or for 2 minutes after the stream ends, instead of all night after the car is switched off. Head units are also recognized by Bluetooth device class (car audio, handsfree), and `Cloudrive` and `VW BT` were added to the name keywords; headsets and wearables are excluded. Auto-connect stage timing is logged from the head unit's ACL. Not verified in a car.
- CarWith entry: support current CarWith and older builds without `CarlifeAdbActivity`. mcarplay attaches to channels that are already running, then tries the public entry, then the built-in service when root or a Shizuku UID 0 process is confirmed, and otherwise opens CarWith's settings page. Emulator runs cover these paths; the final commit was not rerun on the emulator matrix or a physical phone.
- Diagnostics: logs and support reports now record the pairing stage and reuse, TEARDOWN responses, screen recovery, receiver events, stream timing and Bluetooth stage timing.
- Tools and documentation: a QQ bot that diagnoses uploaded support reports; a read-only, redacted debug-bridge log API and viewer; duplicate-free log upload in the `remote` debug variant; a HyperOS OS1–OS4 CarWith compatibility matrix; the vehicle coverage table and the README output gallery.
- Validation: 808 JVM tests plus 20 remote bridge tests, 54 Python tests and 20 Node tests; Spotless, standard debug lint and build, standard release lint, remote debug lint and build passed. On 2026-11-04 the merged build was regressed on a WinPlay bench: picture for about 4 minutes, working touch, and sound for the music played in the final seconds. DiPlay, macplay, the VW Passat 2025 and the Chery Arrizo 8 were not retested on this build.

### 简体中文
- 大众帕萨特 2025（`VW4211`，AirPlay `320.17.3`）：SDP 未声明 iAP2 配件服务的车机也会尝试连接；ctrl 邀请先于 Wi-Fi 凭据到达时保持 iAP2；邀请与 mDNS 等待窗口从确认看到广播起算。开启音频改到主线程之外执行。早期构建 2026-11-01 在该车上出画并可触控；当时开启声音曾使会话被车机重置。
- 手动断开：手动停止后对该接收端记 30 秒冷却，车机蓝牙 ACL 不会再在半秒后自动重新拉起连接；手动点「连接」可解除冷却。屏幕流与会话 TEARDOWN 在后台发送后再释放蓝牙和 Wi-Fi，新连接等旧清理结束再开始。
- 配对复用：完整配对后，只有签名与 pair-verify 都通过才保存接收端身份，之后直接 pair-verify。只有明确的认证错误会清除信任；EOF、HTTP 403 和忙碌应答保留信任。
- 从车机原厂界面返回：记录真实的屏幕归属。车机在会话中接管屏幕后，下一次 `requestUI` 只重建屏幕流（同一显示的 TEARDOWN、SETUP、RECORD），CarWith、音频与控制会话保持运行。只有源与输出尺寸不同且车机持续要关键帧时才转码。
- 奇瑞艾瑞泽 8：MFi 固定使用一次 32 字节挑战和 iPhone 的请求头；手机主动蓝牙连接快速失败后等车机回连；`CHERY / Tiggo / srcvers 320.17.7` 每条控制连接最多发一次 RECORD；有序断开前先停心跳与新请求。已记录的一次实车运行约 0.5 秒完成认证、点击后约 12 秒出画；单次 RECORD 与断开改动尚未上车复测。
- 方向盘媒体键：按 HID 描述符展开位图与数组报文，每次按下只触发一次，按住每 1.5 秒连发。上一曲/下一曲交给 CarWith，其余按键交给当前媒体会话。艾瑞泽 8 上 8 次按键各触发一次；是否实际切歌未确认。
- 锁屏：会话期间记录息屏/亮屏、解锁、Doze 与电池优化状态；mcarplay 未豁免电池优化时，连接前提示一次。
- 蓝牙自动连接：出站探测只在车机 ACL 已连上、点「连接」或 ACL 自动拉起后 3 分钟内、推流结束后 2 分钟内进行，车辆熄火后不再整夜探测。车机除名称外也按蓝牙设备类别（车载音响、免提）识别，名称关键词新增 `Cloudrive` 与 `VW BT`；耳机与可穿戴设备排除在外。按车机 ACL 记录自动连接各阶段耗时。未在车上验证。
- CarWith 入口：同时支持当前 CarWith 与没有 `CarlifeAdbActivity` 的旧版。先附着已在运行的通道，再尝试公开入口；确认 root 或 Shizuku 为 UID 0 时启动内置服务，否则打开 CarWith 设置页。模拟器结果覆盖这些路径；最终提交未在模拟器矩阵或实体手机上重跑。
- 诊断：日志与诊断报告新增配对阶段与复用、TEARDOWN 应答、屏幕恢复、车机事件、码流时序和蓝牙阶段耗时。
- 工具与文档：可诊断上传报告的 QQ 机器人；只读、脱敏的调试桥日志 API 与查看页；`remote` 调试版日志上传去重；HyperOS OS1–OS4 CarWith 兼容矩阵；车机覆盖表与 README 效果图。
- 验证：808 项 JVM 测试及 20 项 remote 调试桥测试、54 项 Python 测试、20 项 Node 测试，以及 Spotless、standard debug lint 与构建、standard release lint 和 remote debug lint 与构建均通过。2026-11-04 合并构建在 WinPlay 台架回归：约 4 分钟画面、触控正常，最后几秒播放的音乐有声。DiPlay、macplay、大众帕萨特 2025 与奇瑞艾瑞泽 8 未在此构建上复测。

Full changes / 完整变更: [v0.1.3...v0.1.4](https://github.com/wangxso/mcarplay/compare/v0.1.3...v0.1.4)

## [v0.1.3] - 2026-10-31

> First stable release for the manually initiated wireless path validated on the recorded Xiaomi phone and Chery head-unit firmware. Manual phone locking can still end a session; automatic initiation, full cold-start behavior and broader steering-wheel control are not release promises.
> 首个正式版，验证范围限定于已记录的小米手机与奇瑞车机固件上的手动发起无线连接路径。手动锁屏仍可能结束会话；自动触发、完整冷启动及更完整的方向盘控制不在本版承诺范围内。

### English
- Advertise the phone's CarPlay capability alongside its iAP2 Bluetooth service while connecting, and remove both records on stop. Roll back the transport record if capability registration fails. Clarify that a missing receiver-side `…caff` service does not rule out head-unit-initiated CarPlay.
- On a 2022 Chery Arrizo 8 with firmware `M1E_IC2172/82_03_21.387_250619_R`, the remote debug candidate connected wirelessly after the user selected the phone in the head unit's Bluetooth list. The user reported about two hours of normal use, with one phone-lock-triggered exit followed by successful direct reconnection without restarting the head unit. Remote logs now confirm two media sessions totaling about 107 minutes, the longest about 99 minutes, with reconnection to the first video frame in about 26 seconds. The user confirmed the first exit followed phone locking and the final exit ended the test. Sender audio timing showed no accumulated lag; this is not a direct measurement of playback latency. Phone-lock behavior, automatic initiation, full cold-start behavior and a previously observed receiver AirPlay crash after disconnection remain unresolved.
- Validation: 601 JVM tests, 26 Python tests, Spotless, standard debug lint and build, standard release lint, and remote debug lint and build passed.

### 简体中文
- 连接期间在 iAP2 蓝牙服务之外公告手机的 CarPlay 能力，停止时同时撤销；能力公告注册失败时回收传输记录。澄清接收端未声明 `…caff` 不代表不能由车机主动发起 CarPlay。
- 2022 款奇瑞艾瑞泽 8（固件 `M1E_IC2172/82_03_21.387_250619_R`）在车机蓝牙列表手动点手机后，remote debug 修复候选无线连上；用户确认约两小时使用无其他异常，一次手动锁屏退出后可直接重新连接，无需重启中控。remote 日志已确认两轮媒体累计约 107 分钟、最长约 99 分钟，锁屏退出后约 26 秒重新出画；用户确认末次退出为结束测试。发送端音频时间轴未见累计落后，此项不是实际扬声器延迟测量。锁屏退出、自动触发、完整冷启动及此前断开后的车机 AirPlay 崩溃仍未解决。
- 验证：601 项 JVM 测试、26 项 Python 测试、Spotless、standard debug lint 与构建、standard release lint、remote debug lint 与构建均通过。

Full changes / 完整变更: [v0.1.3-test.4...v0.1.3](https://github.com/wangxso/mcarplay/compare/v0.1.3-test.4...v0.1.3)

## [v0.1.3-test.4] - 2026-10-30

> Experimental fix prerelease. Audio mixing and gap filling were tested separately on WinPlay 1.2.5; their combined build and live duck-level adjustment still need device validation. This does not establish real-car compatibility.
> 实验性修复预发布。混音与断流补静音已分别在 WinPlay 1.2.5 验证；组合构建及连接中调整压低音量仍待实机验证，不代表实车兼容。

### English
- Keep the external CarWith audio RTP timeline aligned with elapsed time across upstream stalls: after the first real frame, fill gaps with encoded silence after a 120 ms grace period; skip overdue slots if the sender thread falls more than one second behind. This addresses persistent silence after navigation or short interruptions. In the 20:26–20:48 WinPlay 1.2.5 bench window, the user confirmed normal sound after navigation, pause/resume, track changes and reconnection; sender logs recorded 2,846 silence frames, no skipped slots and no accumulated timeline lag. These results cover the gap-fill build, separately from the mixing build below.
- Add **界面语言 / Language**: the interface can switch between Simplified Chinese (the default, regardless of the system language) and English, covering the main screen, dialogs, car settings, the detection panel, the update page, notifications, the car dashboard and the disclaimer. Android 13 and later also list both languages in the system per-app language settings. Logs, diagnostic reports and protocol fields stay in Chinese.
- After each update, the first launch shows that version's release notes in the chosen language, from the `CHANGELOG.md` entry bundled into the APK; validation lines are omitted, and a fresh install shows the disclaimer instead. The update page also shows only the chosen language's half of the release notes.
- When a target head unit is selected, log once per connection start which Bluetooth services it advertises over SDP and whether the wireless CarPlay iAP2 service (`…caff`) is among them, so a head unit that lacks wireless CarPlay can be told apart from one that is not in its pairing window. An SDP timeout is reported as undetermined, not as missing.
- Navigation prompts over music: CarWith's navigation (9241) and voice (9242) audio is now mixed on the phone with the music (9240) into the one negotiated AirPlay stream. The music fades to -15 dB over 250 ms before a prompt and back over 400 ms after it, instead of being dropped for 500 ms after every prompt packet. Those drops left holes in the RTP timeline; on WinPlay 1.2.5 the music went silent for the rest of the session after the first prompt. Mixing happens before encoding, so the AAC-LC → PCM fallback is unchanged. Bench-tested on WinPlay 1.2.5 with a Xiaomi 17 Pro Max (2026-10-30): music was lowered during prompts and came back afterwards. DiPlay, MacPlay and real cars are not verified. See `docs/AUDIO-DUCKING.md`.
- Add **Music volume during navigation** under car settings → Display (0 to -30 dB, default -15 dB); changes apply immediately while connected. Values other than -15 dB are not verified on device.
- Make live duck-level handoff atomic so the audio worker cannot discard a newer setting while consuming an older one. Stabilize the discovery port-release test by retrying connection resets while still requiring connection refusal to pass.
- Validation: 598 JVM tests and 26 Python tests, `spotlessCheck`, `lintStandardDebug`, `lintStandardRelease`, `assembleStandardDebug`, `lintRemoteDebug` and `assembleRemoteDebug` passed. The signed tag workflow also runs release checks and verifies the APK signature. The combined mixing/gap-fill build, live duck-level adjustment, SDP log, language switching and the release-notes popup are not yet verified on device.

### 简体中文
- CarWith 外部音频断流时保持 RTP 时间轴跟随实际经过时间：首个真实帧之后，超过 120ms 宽限仍缺数据就补编码静音；发送线程落后超过 1 秒时跳过过期帧槽，处理导航或短暂中断后持续无声的问题。20:26–20:48 的 WinPlay 1.2.5 台架中，用户确认导航、暂停恢复、换曲和重连后声音正常；日志累计补静音 2846 帧、跳帧 0，未见时间轴累计落后。该结果来自补静音构建，与下述混音构建分别验证。
- 新增 **界面语言**：界面可在简体中文（默认，不跟随系统语言）和英文之间切换，覆盖首页、各类弹窗、车机设置、检测面板、更新页、通知、车机仪表盘和免责声明；Android 13 及以上也会出现在系统「应用语言」设置中。日志、诊断报告和协议字段保持中文。
- 每次更新后首次打开，按所选语言弹出该版本的更新内容，来源为打包进 APK 的 `CHANGELOG.md` 条目，不显示验证条目；全新安装则先显示免责声明。更新页的发行说明也只显示所选语言那一半。
- 指定目标车机时，每次启动连接记录一次它通过 SDP 声明的蓝牙服务，以及其中是否有无线 CarPlay 的 iAP2 服务（`…caff`），用于区分「车机不支持无线 CarPlay」与「支持但未进入配对窗口」。SDP 超时记为「未确定」，不记为没有。
- 音乐中插入导航提示：CarWith 的导航（9241）与语音（9242）音频现在在手机侧与音乐（9240）混成唯一一条已协商的 AirPlay 音频流，提示前音乐在 250ms 内淡到 -15dB、结束后 400ms 内淡回，不再在每个提示包后丢弃 500ms 音乐。被丢的样本会在 RTP 时间线上留下空洞，WinPlay 1.2.5 上表现为首次导航提示后整个会话无声。混音在编码之前，AAC-LC → PCM 降级不变。已在 WinPlay 1.2.5 + 小米 17 Pro Max 台架验证（2026-10-30）：提示期间音乐压低、结束后恢复；DiPlay、MacPlay 与真实车机未验证。详见 `docs/AUDIO-DUCKING.md`。
- 新增 **车机设置 → 显示 → 导航时音乐音量**（0 至 -30dB，默认 -15dB），连接中调整立即生效；-15dB 以外的取值未实机验证。
- 音量设置改为原子交接，避免音频线程处理旧值时丢掉刚更新的设置。发现服务端口释放测试遇到连接重置时重试，仍要求连接被拒绝才判定通过，减少 CI 偶发失败。
- 验证：598 项 JVM 测试、26 项 Python 测试、`spotlessCheck`、`lintStandardDebug`、`lintStandardRelease`、`assembleStandardDebug`、`lintRemoteDebug` 和 `assembleRemoteDebug` 均通过。签名标签工作流另执行发布检查及 APK 签名校验。混音与补静音的组合构建、连接中调整压低音量、SDP 日志、语言切换和更新内容弹窗尚未实机验证。

Full changes / 完整变更: [v0.1.3-test.3...v0.1.3-test.4](https://github.com/wangxso/mcarplay/compare/v0.1.3-test.3...v0.1.3-test.4)

## [v0.1.3-test.3] - 2026-10-29

> Experimental prerelease: lets phones without Shizuku supply their real Bluetooth address; the new address flow has not been verified on device and this does not establish real-car compatibility.
> 实验性预发布：未使用 Shizuku 的手机也能提供真实蓝牙地址；新的地址流程尚未实机验证，不代表实车兼容。

### English
- Add **本机蓝牙地址** to the connection checklist: receivers such as WinPlay check the phone's real Bluetooth address, which Android hides from ordinary apps. A live Shizuku (or system settings) read wins and is now saved for later sessions without Shizuku; otherwise a manually entered address is used. Entries are validated (placeholder, random, multicast and malformed addresses are rejected), and logs and the support report state the source (`bluetooth.identitySource`) without the address.
- When Shizuku is not ready and no address has been entered or saved, **启动连接** now asks for the phone's real Bluetooth address first, explains where to find it, and continues the connection after it is saved. **仍然连接** keeps the previous behavior.
- README: native video at the receiver's aspect ratio, touch on DiPlay and WinPlay 1.2.5, media keys, the 25-minute WinPlay run, and WinPlay as a bench receiver.
- Validation: 546 JVM tests, 26 Python tests, `spotlessCheck`, `lintStandardDebug`, `lintStandardRelease`, `assembleStandardRelease` and `assembleRemoteDebug` passed. The manual address flow and the new prompt are not yet verified on device.

### 简体中文
- 「连接准备」新增 **本机蓝牙地址**：WinPlay 等接收端会核对手机真实蓝牙地址，而 Android 不让普通应用读取。Shizuku（或系统设置）实时读取优先，并会保存下来供之后没有 Shizuku 时使用；否则使用手动填写的地址。填写会校验格式（拒绝占位、随机、组播及格式错误的地址），日志与诊断报告只记录来源（`bluetooth.identitySource`），不记录地址本身。
- Shizuku 未就绪、且没有手动填写或保存过地址时，点 **启动连接** 会先提示填写本机真实蓝牙地址并说明查找位置，保存后自动继续连接；选 **仍然连接** 则与以前相同。
- README：更新原生视频按接收端宽高比编码、DiPlay 与 WinPlay 1.2.5 触控、媒体键、WinPlay 约 25 分钟运行，以及 WinPlay 桌面测试说明。
- 验证：546 项 JVM 测试、26 项 Python 测试、`spotlessCheck`、`lintStandardDebug`、`lintStandardRelease`、`assembleStandardRelease` 和 `assembleRemoteDebug` 均通过。手动地址流程与新提示尚未实机验证。

Full changes / 完整变更: [v0.1.3-test.2...v0.1.3-test.3](https://github.com/wangxso/mcarplay/compare/v0.1.3-test.2...v0.1.3-test.3)

## [v0.1.3-test.2] - 2026-10-27

> Experimental prerelease: validated on WinPlay 1.2.5 with a Xiaomi phone (release gate met); this does not establish real-car compatibility.
> 实验性预发布：已在 WinPlay 1.2.5 与小米手机上实机验证（满足发布门槛）；不代表实车兼容。

### English
- Fix no CarWith sound when Bluetooth auto-start races a manual start: the auto-start path no longer turns off sound when native CarWith audio is available. Log the first frame of each CarLife audio kind and count frames the parser drops, so a 0-packet session shows whether CarWith sent anything.
- Add **检测当前车机**: collect connection evidence, confirm picture/sound/touch, and atomically save device-specific settings locally. Try one explicit Bluetooth-stage alternative; limit fallback-port and `/info` method probes; reuse confirmed audio preferences only for matching capabilities. Cancellation preserves previous settings, unknown results stay unverified, and no model list or automatic upload is added.
- Treat WinPlay firmware 1.2.5 like 1.2.4: check the real Bluetooth identity before SETUP and keep the network session when WinPlay releases Bluetooth after network authentication. Other WinPlay versions stay conservative.
- Forward receiver next/previous media keys to CarWith, and request a CarWith encode size that keeps the receiver's aspect ratio.
- Add two opt-in compatibility fallbacks in **车机设置 → 显示**, both off by default: retry with an unencrypted session after an ordinary pairing failure, and try the PCM 48 kHz audio baseline when the receiver lists no usable media format.
- Restyle the detection and update entries, the update page and the detection panel to match the app's dark settings style.
- The remote debug flavor logs phone, HyperOS, CarWith and CarLife versions when it connects to the debug server.
- Device validation (2026-10-27, Xiaomi 2509FPN0BC, HyperOS OS4.0, CarWith 4.0.20, Xiaomi CarLife 8.8.5): on WinPlay 1.2.5 with default settings (both fallbacks off, auto-connect on), picture, touch, music and navigation prompts reached the receiver; a session ran about 25 minutes after Bluetooth release; sessions reconnected after a manual disconnect and after manual network loss. Short WinPlay 1.2.4 and DiPlay runs also delivered picture and sound. The detection wizard's interactive flow and the new WinPlay 1.2.5 policy rule were not exercised on device. Details: `docs/CARWITH-ENTRY-FINDINGS.md`.
- Validation: 543 JVM tests, 26 Python tests, `spotlessCheck`, `lintStandardRelease` and `assembleStandardRelease` passed; `lintRemoteDebug` and `assembleRemoteDebug` passed earlier on this branch.

### 简体中文
- 修复蓝牙自动启动与手动启动相互覆盖导致 CarWith 无声：CarWith 原生音频可用时，自动启动不再关闭声音。CarLife 各音频帧类型首帧入日志，并统计解析器丢弃的帧，0 包会话可据此判断 CarWith 是否发送过数据。
- 新增 **检测当前车机**：收集连接证据，由用户确认画面／声音／触控后，按设备原子保存本地配置。蓝牙阶段可显式对照一次，端口及 `/info` 方法探测有界；音频偏好仅在能力匹配时复用。取消保留旧配置，未知结果保持未验证，无需车型列表，不自动上传。
- WinPlay 固件 1.2.5 与 1.2.4 采用相同处理：SETUP 前检查真实蓝牙身份，网络认证后 WinPlay 释放蓝牙时保留网络会话；其他 WinPlay 版本仍按保守策略。
- 接收端的上一曲／下一曲转发给 CarWith；向 CarWith 请求与接收端宽高比一致的编码尺寸。
- 在 **车机设置 → 显示** 新增两个兼容兜底开关，均默认关闭：普通配对失败后改用明文会话重试；接收端未声明可用的媒体音频格式时按 PCM 48kHz 基线尝试。
- 「检测当前车机」「检查更新」入口、更新页和检测面板改为与应用一致的深色设置风格。
- remote 调试版本连上调试服务器时自动记录手机、HyperOS、CarWith 与 CarLife 版本。
- 实机验证（2026-10-27，小米 2509FPN0BC、HyperOS OS4.0、CarWith 4.0.20、小米 CarLife 8.8.5）：WinPlay 1.2.5 默认设置（两个兜底开关关闭、「上车自动连接」开启）下，画面、触控、音乐和导航提示到达接收端；蓝牙释放后会话持续约 25 分钟；手动断开及手动断网后均能重连。WinPlay 1.2.4 与 DiPlay 短时实测亦出画面和声音。检测向导的实机交互及新的 WinPlay 1.2.5 策略规则未经实机验证。详见 `docs/CARWITH-ENTRY-FINDINGS.md`。
- 验证：543 项 JVM 测试、26 项 Python 测试、`spotlessCheck`、`lintStandardRelease` 和 `assembleStandardRelease` 均通过；`lintRemoteDebug` 与 `assembleRemoteDebug` 已在本分支此前通过。

Full changes / 完整变更: [v0.1.3-test.1...v0.1.3-test.2](https://github.com/wangxso/mcarplay/compare/v0.1.3-test.1...v0.1.3-test.2)

## [v0.1.3-test.1] - 2026-10-27

> Experimental prerelease: receiver policy and Wi-Fi/CarWith fixes passed offline checks; receiver-specific behavior and real-car media stability still need device validation.
> 实验性预发布：接收端策略及 Wi-Fi/CarWith 修复已通过离线检查；接收端专项行为和真实车机媒体稳定性仍待实机验证。

### English
- Add one receiver compatibility policy based on Bluetooth identity/firmware/EA, mDNS features/srcvers, AirPlay `/info` capabilities and current-session state. Pairing, Bluetooth handoff, recovery exceptions, audio selection and compatibility memory now follow the same endpoint evidence; unknown receivers remain conservative.
- Keep active Wi-Fi video sessions alive when a receiver releases Bluetooth after network handoff, and report automatic Bluetooth loss separately from a user disconnect.
- Stabilize same-LAN Wi-Fi and CarWith setup by refreshing stale network bindings and respecting system network-picker and join lifecycles.
- Advance the Android base version to `0.1.3` (`versionCode=1030000`); tagged builds identify `v0.1.3-test.1`.
- Validation: 493 JVM tests, 26 Python tests, `spotlessCheck`, `lintStandardRelease` and `assembleStandardRelease` passed. No new vehicle-compatibility claim is made; receiver behavior and full media regression still need device validation.

### 简体中文
- 新增统一接收端兼容策略，依据蓝牙身份/固件/EA、mDNS features/srcvers、AirPlay `/info` 能力及本轮会话状态，统一决定配对、蓝牙交接、恢复例外、音频选择和兼容记忆；未知接收端继续采用保守策略。
- 接收端完成网络交接并释放蓝牙时，保留仍在运行的 Wi-Fi 视频会话；诊断中区分蓝牙自动断开与用户主动断开。
- 通过刷新过期网络绑定并正确处理系统选网框和入网生命周期，提升同局域网 Wi-Fi 与 CarWith 启动流程的稳定性。
- Android 基础版本升级为 `0.1.3`（`versionCode=1030000`）；标签构建记录 `v0.1.3-test.1`。
- 验证：493 项 JVM 测试、26 项 Python 测试、`spotlessCheck`、`lintStandardRelease` 和 `assembleStandardRelease` 均通过。不新增实车兼容声明；接收端行为及完整媒体回归仍待实机验证。

Full changes / 完整变更: [v0.1.2-test.1...v0.1.3-test.1](https://github.com/wangxso/mcarplay/compare/v0.1.2-test.1...v0.1.3-test.1)

## [v0.1.2-test.1] - 2026-10-26

> Experimental prerelease: GitHub updates have passed offline validation;
> on-device installation, permissions and post-upgrade connection regression remain pending.
> 实验性预发布：GitHub 更新已通过离线验证；手机端安装、权限和升级后连接回归仍待完成。

### English
- Add a main-screen GitHub update flow with release notes, stable/preview channels, cancellable APK downloads and explicit Android installer confirmation.
- Verify download size/SHA-256, package/version, Android requirements and the installed signing certificate; refuse downgrades and standard APK updates for the remote flavor.
- Record release tags in tagged builds to compare preview iterations; explain when older/local builds lack enough metadata to compare the same base version.
- Advance the Android base version to `0.1.2` (`versionCode=1020000`) and record `v0.1.2-test.1` in the tagged APK. In-place upgrades require the same signing key.
- Document update behavior and device acceptance checks. On-device installation and connection regression remain pending.
- Offline validation: 449 JVM tests (37 update tests), 26 Python tests, formatting, standard debug/release lint and standard debug/release plus remote debug APK builds.

### 简体中文
- 首页新增 GitHub 更新入口：更新说明、正式/预发布频道、可取消 APK 下载，最后由用户在 Android 系统安装器确认。
- 检查大小/SHA-256、包名/版本、Android 要求及当前签名证书，阻止降级和 remote 版安装标准发行 APK。
- 标签构建记录发行标签以比较预发布先后；旧版/本地包缺少同基础版本比较信息时明确说明。
- Android 基础版本升级为 `0.1.2`（`versionCode=1020000`），标签 APK 记录 `v0.1.2-test.1`。覆盖升级须使用同一签名密钥。
- 补充更新机制与设备验收文档；手机端安装及连接回归仍待完成。
- 离线验证：449 项 JVM 测试（其中 37 项更新测试）、26 项 Python 测试、格式、standard debug/release lint、standard debug/release 与 remote debug APK 构建。

Full changes / 完整变更: [v0.1.1-test.2...v0.1.2-test.1](https://github.com/wangxso/mcarplay/compare/v0.1.1-test.2...v0.1.2-test.1)

## [v0.1.1-test.2] - 2026-10-26

> Experimental prerelease: diagnostics fixes have passed offline checks only;
> on-device permission prompts, concurrent self-test and Bluetooth-drop reporting remain to be verified.
> 实验性预发布：诊断修复仅完成离线验证，实机权限弹窗、自检与连接并行及蓝牙断开报告仍待确认。

### English
- Diagnostics: a Bluetooth link drop during Wi-Fi join, or an exception after it, is recorded as `BT_LINK_CLOSED` instead of a user stop; exceptions keep the stage-specific code (`SETUP_FAILED`, `CARWITH_FAILED`, …) instead of `CONNECTION_INCOMPLETE`.
- Diagnostics: CarWith self-tests use their own timeline (`track=self_test`), so a self-test and a CarPlay attempt no longer cancel each other's records.
- Diagnostics: showing a permission dialog is no longer recorded as a failed attempt; only a denial is (new code `WIFI_PERMISSION` for Android 13+).
- Diagnostics: a video stream that ends after frames were sent is recorded as a normal stop, not a failure.
- Reports: known names are replaced only as whole words, and a `name` label inside an identifier such as `serviceName=` is no longer treated as a name.
- Diagnostic records are written on a background thread, outside the timeline lock, so video, audio and UI threads no longer wait on disk writes.
- Validation: 412 JVM tests, 26 Python tests, formatting, Android lint and local APK builds passed. No new vehicle-compatibility claim is made.

### 简体中文
- 诊断：加入热点期间蓝牙链路断开（或随后发生异常）记为 `BT_LINK_CLOSED`，不再记成用户停止；异常保留阶段错误码（`SETUP_FAILED`、`CARWITH_FAILED` 等），不再统一记为 `CONNECTION_INCOMPLETE`。
- 诊断：CarWith 自检使用独立时间线（`track=self_test`），自检与 CarPlay 连接不再互相顶掉记录。
- 诊断：弹出权限对话框不再记为连接失败，只有拒绝授权才记录（Android 13+ 新增错误码 `WIFI_PERMISSION`）。
- 诊断：已发出视频帧后视频连接结束记为正常结束，不再算作失败。
- 报告：已知名称只按完整单词替换；`serviceName=` 这类标识符里的 `name` 不再被当作名称。
- 诊断记录改在后台线程、时间线锁外写盘，视频、音频和界面线程不再等待磁盘写入。
- 验证：412 项 JVM 测试、26 项 Python 测试、格式、Android lint 和本地 APK 构建通过；不新增实车适配声明。

Full changes / 完整变更: [v0.1.1-test.1...v0.1.1-test.2](https://github.com/wangxso/mcarplay/compare/v0.1.1-test.1...v0.1.1-test.2)

## [v0.1.1-test.1] - 2026-10-26

> Experimental prerelease: diagnostics changes have passed offline checks only;
> on-device export, permission interactions and Xiaomi connection regression remain pending.
> 实验性预发布：诊断改动仅完成离线验证，实机导出、权限交互及小米连接回归仍待完成。

### English
- Add connection-stage IDs, error codes/advice and a main-screen redacted support-report export button.
- Preserve bounded previous-process logs, critical JSONL events, uncaught stacks and app-only system exit evidence.
- Distinguish native media input from transport writes; include format and memory samples without per-frame disk logging.
- Include APK/signing fingerprints, component versions, permissions and network snapshots; redact common credentials, wire dumps and identifiers.
- Add an offline analyzer and regression tests. No automatic upload is introduced.
- CI: share one build-setup action, cache pip, skip documentation-only changes and add APK size/SHA-256 job summaries.
- Signed workflow: reject a wrong keystore password or alias before building, upload reports on failure, and update an existing release when re-run.
- Validation: 399 JVM tests, 26 Python tests, formatting, Android lint and local APK builds passed. No new vehicle-compatibility claim is made.
- Android app version advances to `0.1.1` (`versionCode=1010000`); GitHub tag `v0.1.1-test.1` identifies the prerelease. Signed upgrades require the same signing certificate; local debug builds use a different certificate.
- Diagnostics are evidence, not guaranteed root-cause attribution. Review redacted reports before sharing; no automatic upload is introduced.

### 简体中文
- 新增连接阶段/会话编号、错误码与处置提示，首页可直接导出脱敏诊断报告。
- 有界保留最近进程日志、关键 JSONL 事件、堆栈及本应用系统退出证据。
- 区分原生媒体输入和实际发送计数，补充格式与内存采样，避免逐帧写盘。
- 报告包含 APK/签名指纹、组件版本、权限和网络快照，处理常见凭据、原始报文和标识信息。
- 新增离线分析器和回归测试，不会自动上传日志。
- CI：两个工作流共用构建环境配置，缓存 pip，仅改文档时跳过构建，并在运行摘要中显示 APK 大小与 SHA-256。
- 签名工作流：构建前即校验 keystore 密码与别名，失败时上传报告，重跑时更新已存在的 Release 而非报错。
- 验证：399 项 JVM 测试、26 项 Python 测试、格式、Android lint 和本地 APK 构建通过；不新增实车适配声明。
- Android 应用版本升级为 `0.1.1`（`versionCode=1010000`），GitHub 标签为 `v0.1.1-test.1`。正式签名覆盖更新需使用同一证书；本地 debug 包使用不同证书。
- 诊断报告只表明已记录的事实，不能保证还原所有根因；分享前仍须检查脱敏结果，不会自动上传。

Full changes / 完整变更: [v0.1.0-test.4...v0.1.1-test.1](https://github.com/wangxso/mcarplay/compare/v0.1.0-test.4...v0.1.1-test.1)

## [v0.1.0-test.4] - 2026-10-26

### English

**Added**
- README badges for Android CI, the latest release, release downloads, Android 12+, MIT licensing, experimental status and GitHub stars.
- A versioned bilingual changelog, linked from both READMEs and included in source upload bundles.

**Changed**
- Tagged releases now use the matching changelog entry as their GitHub release notes, instead of only generating a commit link.
- Missing, empty or duplicate release-note entries stop publication before signing.
- The discovery responder's port-release assertion now allows bounded kernel shutdown latency, avoiding an immediate-connect race seen on hosted CI runners.

**Validation and scope**
- No application runtime changes compared with `v0.1.0-test.3`; this is a documentation and release-process update.
- The existing 364 JVM tests, Android lint, formatting checks and APK build are retained as release gates; release-note extraction has dedicated Python tests.
- The APK still reports Android version `0.1.0`, as in the previous test release. The GitHub tag identifies this prerelease iteration.
- APK, SHA-256 checksums and signing-certificate information are published as release assets. Keep the previous signing key for in-place updates.
- Xiaomi-to-DiPlay video, music and touch have bench-test evidence. Real vehicles, navigation announcements, pause/resume and extended stability still require validation.

### 简体中文

**新增**
- 中英文 README 徽章：构建状态、最新版本、Release 下载量、Android 12+、MIT 许可证、实验状态和 Stars。
- 按版本维护的中英文 changelog；两份 README 均提供入口，源码上传包也包含更新日志。

**调整**
- 标签发布直接读取对应版本的 changelog 作为 GitHub Release 正文，不再只有自动生成的提交链接。
- 对应更新说明缺失、为空或重复时，在签名前终止发布。
- 发现服务的端口释放断言改为有界等待内核完成关闭，避免托管 CI 上立即重连探测产生的竞态误报。

**验证与范围**
- 相比 `v0.1.0-test.3` 没有应用运行逻辑变化，本次为文档与发布流程更新。
- 保留 364 项 JVM 测试、Android lint、格式检查和 APK 构建门槛；为更新说明提取新增 Python 专项测试。
- APK 在 Android 中仍显示 `0.1.0`，与上一测试版一致；GitHub 标签区分本轮预发布。
- Release 附带 APK、SHA-256 校验文件和签名证书信息；覆盖更新需沿用上一版签名密钥。
- 小米到 DiPlay 的画面、音乐和触控已有测试证据；实车、导航提示、暂停恢复和长时间稳定性仍待验证。

Full changes / 完整变更: [v0.1.0-test.3...v0.1.0-test.4](https://github.com/wangxso/mcarplay/compare/v0.1.0-test.3...v0.1.0-test.4)

## [v0.1.0-test.3] - 2026-10-26

### English
- Fixed uncaught heartbeat interruption during normal CarLife shutdown, with a 20-cycle regression test.
- Stopped the session's CarLife source and native audio bridge when video streaming ends; guarded stale video callbacks from cleaning up a replacement session.
- Documented Xiaomi/DiPlay disconnect evidence and intentional receiver-loss, manual-disconnect and reconnect checks; no new heartbeat FATAL was observed in that device regression.
- Shipped mcarplay branding, the Mi-style launcher icon and the existing CarWith video/audio/touch bridge.
- Local verification: 364 JVM tests and 12 Python tests passed, alongside formatting, lint and build checks. The signed GitHub APK workflow completed successfully.

### 简体中文
- 修复 CarLife 正常停止时心跳线程中断产生未捕获异常的问题，新增连续 20 次启停回归。
- 视频结束时停止本轮 CarLife 源和原生音频桥；隔离旧视频回调，避免清理替代会话。
- 补充小米与 DiPlay 断连证据，以及接收端丢失、手动断开和重连记录；设备回归未新增心跳 FATAL。
- 包含 mcarplay 品牌、Mi 风格启动图标和已有 CarWith 视频、音频、触控桥接。
- 本地验证：364 项 JVM 测试、12 项 Python 测试、格式检查、lint 和构建通过；GitHub 签名 APK 流程成功。

[v0.1.0-test.4]: https://github.com/wangxso/mcarplay/releases/tag/v0.1.0-test.4
[v0.1.1-test.1]: https://github.com/wangxso/mcarplay/releases/tag/v0.1.1-test.1
[v0.1.0-test.3]: https://github.com/wangxso/mcarplay/releases/tag/v0.1.0-test.3
