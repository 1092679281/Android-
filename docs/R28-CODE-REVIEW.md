# mcarplay R28 / 0.1.15 — 严格审查与验证报告

## 结论
以用户上传的 R27 0.1.14 源码为基线，对照 R26，按 UI 状态机、布局/可访问性、弹窗生命周期、构建与发布、协议回归五个维度审查。由单一助手分维度完成，不代表独立多 Agent 或人工审计。源码修复已落地，Android 编译未通过环境准备阶段；不得标为已编译、已发布、实车验证完成。没有生成 APK。

## 审查发现与修复

| 编号 | 严重度 | 发现与处理 |
|---|---|---|
| R28-01 | 高 | 横屏固定英雄卡可能高度不足导致连接操作裁切；增加紧凑高度/大字体单列回退和实际布局高度检查，改用相对 padding，扣除侧边系统 inset。删除捕获旧方向的延迟排版。|
| R28-02 | 中 | GlassDock 外部尺寸不变时子项重排可能保留旧动画目标；使用实际子项 RectF 更新，布局、分离及重附着时清理/复位；避免重复相同 tint 资源分配。|
| R28-03 | 中 | R27 的永久 LayoutTransition 会响应后续同父布局变化；改为一次性 AutoTransition，快速操作前结束旧过渡，隐藏或禁用动画时直接应用。|
| R28-04 | 中 | Snackbar 快速替换及后台调用的生命周期风险；主线程执行、每次 generation、旧回调失效、销毁清理，并适配侧边安全区。|
| R28-05 | 中 | PanelWindow 静态列表的回调可能间接强持有弹窗视图；在 decor detach 时移除登记，并按 Activity 所属关系重算。|
| R28-06 | 中（继承） | 两种通用弹窗 dismissOnClick=false 时仍禁用按钮，导致校验重试不可用；仅关闭型动作禁用，横排消息操作改为等宽，允许长文案换行。|
| R28-07 | 中 | 导航子项高度不一致、读屏重复文本及滑块状态恢复可能覆盖持久值；统一高度、父级标签、子文字不单独朗读、设置 labelFor，关闭滑块视图自动保存，保留 prefs 为唯一数据来源。|
| R28-08 | 中（交付缺口） | 两个上传源码包均缺少 .github、.editorconfig、.gitignore；新增独立无签名/无发布 CI 检查工作流及按 AGENTS.md 描述重建的配置，不声称复原原仓库配置。原签名脚本版本、标签、versionCode 更新为 0.1.15 / 1150000，改为只检查格式而不在签名时静默修改源码。|

修复属于源码层面，具体交互效果和 Android API 类型检查仍需要完整编译和真机测试。未修改 R26 的 206 个非 UI/法律主 Kotlin/Java 文件；MainActivity 的 UI 接入有变化，不等于已证明连接行为无回归。

## 实际执行
- JDK 21 可用；无 Android SDK、Gradle 8.10.2 缓存。两次 Gradle wrapper（修复前后）均报 `java.net.UnknownHostException: services.gradle.org`，未进入 Gradle task。Spotless、Android JUnit、Lint、AAPT、DEX、APK 全部未执行。没有签名文件，也没有擅自更换证书。
- Kotlin 1.9.0 PSI 解析：全包 Kotlin/Gradle Kotlin DSL 文件 458 个，0 语法错误。仅解析，不是 Kotlin 2.0.21/Android 类型检查。
- 独立 Kotlin/JVM 编译 `UiLayoutPolicy.kt` + smoke：7 项通过；另新增 JUnit 测试，待 Android Gradle 执行。
- Python unittest：87 项通过；Node debug-bridge：20 项通过。
- R27 静态验证器：148 个主资源 XML 可解析；浅深色各 824 项颜色组合对比度检查通过，最低 4.70:1 / 4.66:1；9 个原布局 ID 保留，206 个非 UI/法律主源码与 R26 字节一致。这些不是 AAPT 或 WCAG 全量认证。

## 复验方式
在有 JDK 21、Android SDK Platform 35、Build Tools 35.0.0、网络依赖的环境执行：

```sh
./gradlew --no-daemon spotlessCheck :app:testStandardDebugUnitTest :app:lintStandardDebug :app:assembleStandardDebug
./gradlew --no-daemon :app:testRemoteDebugUnitTest --tests 'com.mcarplay.app.bridge.*' :app:assembleRemoteDebug
python -m unittest discover -s tools -p 'test_*.py'
node --test tools/debug-bridge/*.test.mjs
```

若 Spotless 不通过，先运行 spotlessApply 并审查 diff，再重新跑全门禁。CI 文件 `.github/workflows/r28-build-check.yml` 可在导入仓库后手动运行，输出报告和 debug APK，不发布、不使用签名秘密；当前未触发远端 CI。Windows 原签名升级包使用 `../archive/legacy-build-scripts/build-r28-signed.ps1`，必须在本地有原签名密钥，并校验指纹。Debug APK 不可当作原签名升级包。

## 放行条件
1. Spotless、standard/remote 单测、Lint、两种 debug APK 真实构建通过。
2. 实机检查系统动画关闭、快速切页/折叠、提示覆盖、横竖屏、RTL、字体 1.0–2.0、深色和着色持久化、TalkBack、弹窗操作及旋转。
3. 同一手机和车机对比 R26 与 R28 的连接/取消/断开/重连、画面、触控、音频、诊断导出。若长文案弹窗在超短横屏仍溢出，继续整改。
4. 正式签名、包名、版本号及更新路径验证后再发布。Liquid Glass 仍为 Android 模拟材质，真实折射及苹果级物理动画未完整实现。
