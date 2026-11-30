# R58.5.2 全仓维护审查（2026-11-28）

## 审查基线与证据

- 基线：R58.5.2 重建源码，838 个文件。原始指纹曾出现 `84c953fa8c72caded48f42f9437380484adfe0210f355254dda7e93fe8e775d8` 与 `152cc1d2bd5f657fbe071456515956b2207303cc4e39214fb021eb4f8eaee3d3` 两种结果；差异仅为 `SessionController.kt` 一处条件表达式换行。CI 现对这一处空白差异做精确规范化，规范化指纹为 `152cc1d2bd5f657fbe071456515956b2207303cc4e39214fb021eb4f8eaee3d3`。
- 生产 Kotlin：259 个文件、57,577 行；单元测试 Kotlin：231 个文件；Remote Kotlin：17 个文件。
- 最新已完成的全量 CI 基线：`46117536650`。Standard 1,493 tests / 0 failures；Remote 1,518 tests / 0 failures；Standard Debug lint、Debug APK、两个 Release/R8 构建和 Android 17 启动冒烟均通过。
- 同一 CI 的 Lint 报告仍有 62 条当前 warning；74 条 warning 被 baseline 隐藏，baseline 另有 278 条已不存在的旧记录。Lint 通过只表示没有新增阻断错误，不表示源码没有问题。
- CI 冒烟日志显示启动后前台 Activity 为 Android PermissionController。它证明 APK 能安装并触发启动流程，不等同于完整 UI 操作验收。
- 当前源码没有 `app/src/androidTest` 仪器测试；没有真实 E2LB 车辆验收证据。

## 已确认的结构性风险

### 1. ReceiverObservationRuntime 存在旧观察对象覆盖竞态（已修复，高优先级）

- 原 `attach()` 先调用 `isCurrent()`，随后无锁写入 `claimed`，再调用状态机 `detection.attach()`。两个同一 epoch 的候选并发时，旧 session 可能在新 session 检查通过后最后写入，导致 `claimed` 倒退；即使下游状态机拒绝旧观察对象，运行时仍会把它记录为当前 owner。
- 原 `collecting()` 只比较 binding，没有比较 `draft.observation`，在同一车机的新旧连接之间可能把旧观察对象误判为正在采集。
- 现在使用 `ReceiverObservationOwnership` 在同一锁内完成 epoch 变更、单调 claim 和下游 attach；只有状态机真正接受观察对象才提交 owner，并要求 `collecting()` 的观察对象与 draft 精确相等。
- 增加旧 session 不能覆盖新 session、下游拒绝不提交 owner、epoch 变化使旧观察对象失效三项回归测试。

### 2. 会话编排层仍是 God Object（高优先级）

- `SessionController.kt`：6,434 行；`onCarPlayEndpoint()` 约 1,498 行；`startAudioChannelLocked()` 约 204 行。
- 该对象同时管理 Bluetooth、端点交接、Wi-Fi 入网、AirPlay 配对/SETUP、视频/音频启动、UI 回调、重连、诊断和清理。
- 当前主源码没有 `session/` 包。仓库的 `ARCHITECTURE-REFACTOR.md` 也明确记录 Phase 1 起尚未开始。
- 生命周期归属仍由多种 token/epoch/引用比较/全局标志共同决定。多个标志分别有局部合理性，但组合后难以证明旧回调不能影响新一轮。
- 收尾仍有轮次重置、车机拆流、终态断开等多套手工清理路径；遗漏资源的回归风险较高。

### 2. 核心类职责过宽（高优先级）

| 文件 | 行数 | 主要风险 |
|---|---:|---|
| `SessionController.kt` | 6,434 | 会话编排、资源所有权、重试和清理混合 |
| `AirPlayClient.kt` | 3,787 | RTSP、配对、加密、iAP 隧道、事件、音频/视频协商混合 |
| `MainActivity.kt` | 2,623 | Activity 生命周期、权限、布局、连接状态和 UI 更新混合 |
| `Iap2SenderSession.kt` | 2,143 | 帧泵、认证、Wi-Fi 解析、EA/HID、端点状态混合 |
| `VideoSender.kt` | 1,880 | 编码器、转码、队列、网络发送、输入路由混合 |

不应机械地按行数拆文件；应按状态所有权、线程所有权和资源生命周期拆成可独立测试的组件。

### 3. 取消与等待路径过度依赖阻塞式轮询（高优先级）

- 生产源码检出 56 处 `Thread.sleep()`，其中 24 处在 `SessionController.kt`，另有多个 `CountDownLatch` 等待点。
- 全部 56 处不自动判定为错误：协议定时和退避可能需要等待；但会话取消、网络状态、端点到达、资源关闭等事件不应依赖睡眠结束后才轮询标志。
- 生产源码约有 234 处 `@Volatile`、237 处 `synchronized`、74 处显式 `Thread(...)`。这说明并发控制分散，后续必须按共享状态建立所有者与锁顺序表，不能仅凭增加 `volatile` 解决竞态。
- `Bg` 使用无界 cached thread pool；其中有长等待/轮询任务。反复连接失败或任务阻塞时存在后台线程数量无上限的风险，后续需要按短任务与长任务分类，不能直接换成固定线程池以免阻塞清理任务。
- `ReceiverDetectionRuntime.initialize()` 是一次性初始化；若配置文件 I/O 的三次重试全部失败，`storeReadiness` 会永久完成为 false，进程内不会重新加载配置存储。当前会安全地退化为无持久绑定，但需要进程重启才能恢复持久配置，后续应设计可控恢复机制。

### 4. 异常处理可观测性不足（中高优先级）

- 生产源码约有 363 处 `runCatching` 和 12 处空 catch 块。
- `Bg.run()` 原先捕获 `Throwable` 并吞掉所有错误；`SenderApp` 的默认未捕获异常处理器也无条件保留进程。两层叠加会吞掉 `OutOfMemoryError`、`LinkageError`、`AssertionError` 等进程不应继续运行的错误。本轮改为只在后台任务边界捕获普通 `Exception`，`Error` 交给平台默认处理器，并增加错误分类测试。
- `Bg` 使用无界 cached thread pool；其中有长等待/轮询任务。反复连接失败或任务阻塞时存在后台线程数量无上限的风险，后续需要按短任务与长任务分类，不能直接换成固定线程池以免阻塞清理任务。
- `ReceiverDetectionRuntime.initialize()` 是一次性初始化；若配置文件 I/O 的三次重试全部失败，`storeReadiness` 会永久完成为 false，进程内不会重新加载配置存储。当前会安全地退化为无持久绑定，但需要进程重启才能恢复持久配置，后续应设计可控恢复机制。
- 部分忽略异常属于关闭 socket、清理资源时的合理容错；风险在于关键状态转换、协议发送和资源释放失败也可能被静默吞掉。
- 后续逐项分级：预期取消/关闭、可恢复错误、终止性错误。终止性错误必须保留诊断原因，不能只记录“失败”或直接忽略。

### 5. UI 与平台兼容性问题（中优先级）

- `TargetPickerController.inflateTargetRow()` 原先使用 `inflate(layout, null)`，设备行根布局的 `layout_marginBottom` 因未生成父容器 LayoutParams 而丢失；现在传入真实父容器并使用 `attachToRoot=false`。
- `BtProfiles` 原先在 Android 31/32 也把 API 33 才加入的 LE Audio profile 放入查询列表；现在只在 Android 13+ 请求该 profile。
- `MainActivity` 对同一个 snackbar 进行了两次 `findViewById`；现在复用同一引用。
- 显示缩放百分比改用双语资源；自定义 Switch drawable 使用 AppCompat 资源加载器。
- 最低 SDK 为 31，视频热状态读取中 API 29 的条件分支是死代码，现已移除。
- `ConnectionDiagnostics` 明确只保存 `applicationContext`，为这个有意的进程级引用增加了说明性 Lint 抑制，不持有 Activity/Service。

### 6. 现有架构测试没有覆盖复杂度和生命周期所有权（中高优先级）

- `ArchitectureRulesTest` 目前主要守依赖方向、包分类和车型名泄漏；没有约束编排入口的复杂度、类规模增长、全局可变状态、阻塞等待、重复清理路径。
- `SessionController` 没有覆盖其完整会话生命周期的专用行为测试。已有测试覆盖很多底层策略，但不能替代“取消/断开/旧回调/新一轮接管”的组合测试。
- 需要增加可执行架构门禁，而不是只保留一份重构方案文档。

## 本轮已修复的具体并发缺陷

### TimingServer start/stop 竞争

旧实现的 `start()` 与 `stop()` 没有共同锁：并发 `start()` 可能同时通过“尚未运行”的检查并分别创建 UDP socket；`socket` 字段只保存最后一个 socket，`stop()` 只能关闭最后写入的实例，先创建的接收线程可能永久阻塞在 `receive()`。`start()` 与 `stop()` 交错时也可能在 stop 返回后重新发布 socket。

修复：

- `start()` / `stop()` 以同一监视器串行化；socket 引用使用 volatile 发布。
- 接收循环退出时只清理自己拥有的 socket，不能清除新一轮启动的 socket 状态。
- 接收/发送异常在非预期关闭时输出诊断。
- 增加并发 start 单 socket 所有权测试、start 与 stop 竞争测试、真实 UDP timesync 往返测试，以及 stop 后可重新启动测试。
- 后台任务只捕获普通 `Exception`；进程级策略将 `Error` 委托给 Android 原有处理器，避免在 VM/链接/断言错误后继续运行；增加错误分类回归测试。
- 更正 AirPlayClient 中关于 `close()` 是否停止 TimingServer 的过期注释。

## 下一轮审查与重构顺序

1. **会话生命周期**：梳理连接、Attempt、配对、推流三层所有权；列出每个状态字段的唯一写入者；先增加组合回归测试，再抽取代码。
2. **统一清理**：把每类资源的 close/stop/release 纳入可幂等的资源所有权清单；逐项比对三种结束原因，不改变协议行为。
3. **AirPlayClient**：分离 RTSP 控制连接、Pairing、iAP tunnel、event channel、媒体协商；确保所有后台线程与 socket 可取消、可等待、可观测。
4. **阻塞等待**：优先将可被事件唤醒的 sleep/latch 替换为有超时的条件等待；协议规定的退避保留并集中管理。
5. **异常策略**：清理空 catch 和宽泛 `runCatching`，只对预期关闭忽略异常，其余写入结构化诊断。
6. **架构门禁**：增加核心类复杂度预算、禁止新增跨层依赖、禁止新增无所有者线程、关键生命周期必须有测试等规则。
7. **真机验收**：Android 仪器测试、真实设备升级/数据保留、E2LB 抓包与连接验收分别记录；CI 绿灯不能替代车辆验收。

## 边界

本审查区分“已复现/已确认缺陷”和“静态风险候选”。超大类、sleep、volatile、runCatching 的数量本身不是每一处都存在 bug；必须沿调用链确认线程、状态和资源所有权后再重构，避免为了消除代码指标破坏协议时序。
