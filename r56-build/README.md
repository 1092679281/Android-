# R56 source reconstruction / R56 源码重建

**Canonical candidate:** R56 / 0.1.43. This is not a stable release and is not vehicle-validated.

## Source of truth

- Repository: `1092679281/Android-` (patch/reconstruction repository; not an Android project at root).
- Maintenance branch: `maintenance/r56-source-of-truth`.
- Exact baseline: R44 / 0.1.31, source artifact from workflow run `45596424156`, artifact ID `15014496262`.
- Baseline archive SHA-256: `d7e3ea795ee908bd77e3f920511f3f0f532ba63b182df23a57624ca58fcc321b` (authoritative exact-baseline pin).
- The embedded R44 per-file TSV contains 647 valid entries; 578 match the files in that pinned archive and 69 do not. This pre-existing manifest inconsistency is reported but is not used as a gate; the archive SHA-256, ordered patch checks and final R56 tree fingerprint are the integrity gates.
- R56 full candidate archive SHA-256: `686f1968b5846fe49e55f9b96032c21d77e5408f281d13434b79831d34afcbff`.
- Organized R56 source archive SHA-256: `877a54f7af496ee4f82a2064fbabab7cccbf1b702d2672828f12620252ffebab`.
- Verified organized tree: 827 files; deterministic tree SHA-256 `29bd33771f52538d918b8f9c2a66e6822b84d3e2c65a9817aff926dcde5fbec5`.

## Rebuild

Run from a checkout of this repository:

```bash
# Restore the exact R44 source archive into ./baseline first.
bash r56-build/rebuild-r56.sh ./baseline
```

The rebuild script:
1. Confirms the R44 embedded TSV structure and reports its 69 stale entries; CI verifies the exact R44 ZIP SHA-256.
2. Verifies every incremental patch against `SHA256SUMS`.
3. Applies R45 through R56 in order, checking each patch before applying it.
4. Applies the R56 source-hygiene patch.
5. Moves historical fingerprints and legacy evidence into `docs/provenance/` and `archive/`.
6. Verifies the final 827-file source tree against the pinned fingerprint.

Patch order is mandatory; do not apply the R56 cumulative patch on top of incremental patches.

## Durable baseline

The R44 Actions artifact expires on 2026-12-25. The validation workflow archives the verified R44 ZIP as a GitHub Release asset named `r44-source-baseline` before relying on it for subsequent reconstructions. A durable Library copy is also kept under `/mcarplay/02-baseline/R44/`.

## Release and security policy

- R56 is a source candidate only. Do not tag it as a stable release before complete Android CI and E2LB vehicle acceptance.
- Do not commit signing keys, keystore passwords, `local.properties`, APKs, raw diagnostic logs, or personal data.
- MFi cryptographic verification, E2LB 0x4300 acknowledgement, 0x4301/Wi-Fi handoff and AirPlay vehicle acceptance remain unresolved or unverified.

## R58.5 标准版在线更新

应用首页的「检查更新」读取本仓库的 GitHub Releases。发布流程使用维护分支重建并通过 CI 的源码，
按发行标签写入 APK 版本，使用固定证书签名，再生成标准 APK 与 `SHA256SUMS.txt`。
`remote` 是另一包名，继续通过自己的诊断产物分发。

- 在 GitHub Actions 配置已有的 `RELEASE_KEYSTORE_B64`、`RELEASE_STORE_PASSWORD`、
  `RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`，并将签名证书公开指纹配置为变量
  `OTA_SIGNER_SHA256`。已有正式安装应继续使用其原签名密钥。可以从原 APK 的
  `apksigner verify --print-certs` 输出读取证书 SHA-256。密钥和密码应存放在仓库 Secrets。
- 在已审查的维护提交上推送递增标签，例如 `v0.1.46-test.1`。工作流通过证书、
  版本和 SHA-256 检查后创建本仓库的 Release 草稿；审核说明和验证范围后再公开。
  应用只会发现已公开、有匹配 APK 的发行项。签名不匹配、版本退回和重复标签都会阻止发布。
- PR 演练使用单次测试密钥签发两个版本，在 Android 17 模拟器覆盖安装，检查版本、
  安装记录和已有通知授权。测试证书只用于该次演练。

## R58.5 座舱界面预览 / 0.1.47

从 [R58.5 验证产物](https://github.com/1092679281/Android-/actions/runs/45998362756/artifacts/15196764293)
解压其中的 `mcarplay-R58.5-0.1.45-candidate-source.zip`。补丁基线有 837 个文件，源码树 SHA-256
为 `ee63699431fde032169ee3bc33cdf6aa6dfa16c0bc7097766c0fbb3e26dc5173`。

在解压后的 Android 项目根目录执行，`kit` 指向本仓库检出的绝对路径：

```bash
kit=/path/to/Android-
for name in R58.5-cockpit-0.1.46.patch R58.5-xiaomi-lacrosse-0.1.47.patch; do
  patch="$kit/r56-build/maintenance/$name"
  git apply --check "$patch"
  git apply "$patch"
done
fix="$kit/r56-build/maintenance/R58.5-cockpit-mfi-retry-stop.patch.bz2"
bzip2 -dc "$fix" | git apply --check -
bzip2 -dc "$fix" | git apply -
bzip2 -dc "$kit/r56-build/maintenance/R58.5-gradle-verification-metadata.xml.bz2" > gradle/verification-metadata.xml
./gradlew --dependency-verification strict spotlessCheck :app:testStandardDebugUnitTest :app:lintStandardDebug :app:assembleStandardDebug
```

自选壁纸和专辑封面用于 mcarplay 的投屏仪表板。壁纸可跟随手机外观或固定浅色、深色。导航和来电显示
需要通知使用权及兼容的投屏布局。车联自动连接会在选定目标车机及识别到小米车联前台服务时尝试启动，
并遵守手动断开冷却和自动重连保护。

0.1.47 面向小米 17 Pro 和 2023 别克新君越。连接页进入小米车联设置，并提供澎湃 OS 后台权限入口。
声音的自动匹配优先复用小米车联原生音频或本次进程已有的音频采集授权。选定「蓝牙断开后保留投屏」
时，该设置只对已经完成 Wi-Fi 交接且正在投屏的会话生效。画质页显示当前会话的目标帧率和缩放，君越相关
布局沿用接收端自报 GM E2LB 及有效通告尺寸的判断。两台目标设备仍需联动验证。

当车机返回的 MFi 挑战签名无法验证时，连接会提示缺少授权验证器或签名验证失败，随后结束本轮会话。应用按车机暂停蓝牙唤醒和小米车联自动重试，仍可手动发起连接。车机实际连接仍需要集成获授权的 MFi 验证器和信任材料。

该分支供界面预览与测试。覆盖升级需要与目标手机原 APK 相同的签名证书。正式 OTA 继续使用上一节的签名流程。
