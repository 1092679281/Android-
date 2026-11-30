# R27 / 0.1.14 — iOS 27 风格 UI 重构

本次基于上传的 R26 0.1.13 完整源码。它是 Android 应用的设计语言重构，不是苹果 iOS 系统组件移植。保留原有连接功能和数据流程，版本号升为 0.1.14，未改变 applicationId 或签名要求。

## 设计依据

- Apple, What's new in Design: https://developer.apple.com/design/whats-new/ （iOS/iPadOS 27 UI Kit，2026-09-17）
- Apple, software platforms: https://www.apple.com/newsroom/2026/09/major-updates-for-apples-software-platforms-are-now-available/ （Liquid Glass 可调着色、可读性改进）
- HIG Materials: https://developer.apple.com/design/human-interface-guidelines/materials
- HIG Tab bars: https://developer.apple.com/design/human-interface-guidelines/tab-bars

## 落地内容

| 范围 | 实现 |
|---|---|
| 主页面 | 背景渐变、较大标题、连接状态卡、胶囊主操作、适应文字缩放的按钮高度 |
| 导航 | GlassDock 自定义 LinearLayout，半透明渐变和描边，320ms 选中胶囊插值；选中位置基于实际子控件 bounds，重布局、RTL、快速点击均有处理 |
| 设置 | 保留原有设置项，新增 0–100% 导航栏着色滑块，保存在独立 ui_appearance preferences |
| 诊断 | 保留日志、导出、蓝牙诊断等，采用共享主题、按压和展开动画 |
| 连接状态 | 状态标题短过渡、分段进度色 240ms 插值，仅实际状态变化时播放 |
| 其他页面 | 更新、车机显示设置、蓝牙分析采用共享浅/深色视觉令牌 |
| 弹窗 | 通用确认、目标车机选择、检测、蓝牙身份、免责声明等统一进出动画和面板圆角；原确认/取消行为不变 |
| 可访问性 | Android 系统字体、语义化颜色、触控尺寸改进、系统动画开关、系统触觉反馈、导航文字对比度检查 |

导航栏与系统手势区分离，保留独立布局空间防止遮挡连接内容；使用渐变、透明度和高光描边模拟材质，不包含真实背景采样模糊、折射或苹果私有渲染引擎。并非每一项 iOS 系统动效都已复刻；系统级权限对话框、键盘、通知、CarWith 输出内容仍由各自系统/应用控制。没有使用 SF Pro 或 SF Symbols 专有资产。原 docs/screenshots 为历史截图，不代表 R27 实机外观。

## 验证记录

- `python tools/verify_r27_ui.py <R26源码ZIP>`：通过，148 个主资源 XML 可解析；9 个原布局文件的 ID 全部保留，除 tabBar 从 LinearLayout 改为 FrameLayout 外，原 ID 对应的 View 类型保持不变；206 个非 UI/法律主 Kotlin/Java 文件逐字节不变。浅/深色各 824 项计算对比度检查，最低分别为 4.70:1、4.66:1（只验证指定颜色组合及模拟背景，不代表整应用 WCAG 合规）。
- `python -m unittest discover -s tools -p 'test_*.py'`：87 项通过；此为 Python 工具测试，并非 Android UI 或协议测试。
- `./gradlew --offline spotlessCheck :app:testStandardDebugUnitTest :app:lintStandardDebug :app:assembleStandardDebug`：未运行到任务阶段；环境无已缓存 Gradle 8.10.2 且无法解析 services.gradle.org，Android SDK 亦不可用。未生成 APK、未做真机录屏、未完成 Kotlin 编译及 AAPT/Lint 校验。

## 构建与验收

使用 JDK 21、Android SDK Platform 35、Build Tools 35.0.0。先执行 `./gradlew spotlessApply spotlessCheck :app:testStandardDebugUnitTest :app:lintStandardDebug :app:assembleStandardDebug :app:testRemoteDebugUnitTest --tests 'com.mcarplay.app.bridge.*'`。
Windows 原签名发布使用 `../archive/legacy-build-scripts/build-r27-signed.ps1`；原 R26 签名脚本是历史记录，不能用于 0.1.14。保留原签名密钥，不使用 debug 证书冒充正式升级包。

实机必须检查：360dp 窄屏、大字体、横屏和 RTL；浅深色切换；连续快速切页、旋转与恢复；着色滑块重启持久化；系统关闭动画；连接/取消/断开、日志导出、免责声明及权限弹窗；与 R26 使用同一车机做连接、视频、音频和触控回归对比。未验证之前不要标记正式发布或声称全量 iOS 27 一致。
