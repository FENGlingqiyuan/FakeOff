# 息屏伪装 v1.0.0 — 实测报告

测试日期：2026-12-18。  
主测试机：官方 AOSP 模拟器 `fakeoff_api32`，Android 12（API 32，`sdk_phone64_x86_64`），分辨率覆盖 640×1280、density 240，root 仅用于自动化脚本注入 `sendevent` 音量键，以模拟用户按住实体键；应用本身不申请 root。  
Shizuku：13.6.0（先通过 ADB 启动服务，再在应用内授权）。

辅助测试：MuMu Android 12（Xiaomi 23127PN0CC 识别、900×1600），用于早期 UI 与基础快速点击验证。后来发现 MuMu 的定制最近任务/多显示界面不符合原生行为，因此正式判定以 AOSP 模拟器为准。

> **v1.1.0 追加测试见本文末尾「v1.1.0 真机反馈修复与复测」**。下半部分完整保留了 v1.0.0 的原始测试记录，便于对照缺陷修复过程。

## 结果总览

| 编号 | 测试项 | 结果 | 判断依据 |
| --- | --- | --- | --- |
| T01 | release 构建、签名、zipalign | 通过 | Gradle `BUILD SUCCESSFUL`；`apksigner verify --verbose` 为 `Verifies`；`zipalign -c 4` 为 `Verification succesful` |
| T02 | 单元测试 | 10/10 通过 | `UnlockConfigTest` 5 个、`TapSequenceTrackerTest` 5 个；JUnit XML 中 failures=0 errors=0 |
| T03 | Android Lint | 0 错误，16 警告 | `lintRelease` 任务成功；HTML/XML 报告 |
| T04 | 首页、解除方式开关、步进器 | 通过 | 点击后 SharedPreferences 中 `tap_count=3`；摘要同步更新 |
| T05 | 普通触摸无反应 | 通过 | 伪装期间单次点击后 `topResumedActivity` 仍为 `.FakeOffActivity` |
| T06 | 自定义快速点击解锁 | 通过 | 设为 3 次：2 次点击后仍在黑屏；再一次快速连点 3 下退出，日志 `reason=tap` |
| T07 | 默认 5 次快速点击 | 通过 | MuMu 与 AOSP 早期回合均验证：单次点击无效，5 连点退出 |
| T08 | 单次/未达阈值长按 | 通过 | 音量下 1.0 秒后仍在黑屏；未达到 1.2 秒不退出 |
| T09 | 长按音量上键 | 通过 | 1.5 秒后退出，`reason=volume_up` |
| T10 | 长按音量下键 | 通过 | 1.5 秒后退出，`reason=volume_down` |
| T11 | 同时长按音量上+下 | 通过 | 两键同时按住 1.5 秒后退出，`reason=volume_both` |
| T12 | 短按音量键 | 通过 | 短按后保持黑屏；`input keyevent 24/25` 未解开或退出伪装 |
| T13 | 返回键 | 通过 | 设备所有者模式和基础模式下按 KEYCODE_BACK 均保持黑屏；无设备所有者且有 Shizuku 时同样保持 |
| T14 | 主页自动拉回（非设备所有者） | 通过 | 注入 KEYCODE_HOME 后 0.25 秒内 `topResumedActivity` 已是 `.FakeOffActivity`；日志显示 overlay=true 的 reassert |
| T15 | 仅 Shizuku 兜底（撤销悬浮窗） | 通过 | `appops ... SYSTEM_ALERT_WINDOW ignore` 后，Home 后 0.7 秒内回到 `.FakeOffActivity`；日志显示 `overlay=false`，Shizuku 执行 `am start` 返回 exit=0，提示 “its current task has been brought to the front” |
| T16 | 最近任务/多任务 | 通过（AOSP，设备所有者锁任务）；基础/Shizuku 下 KEYCODE_APP_SWITCH 被应用吞掉，未出现桌面切换 | 原生模拟器上未观察到退出；MuMu 定制最近任务界面未作为通过依据 |
| T17 | 接通电源解锁（起始未插电） | 通过 | 进入时 `pluggedAtStart=false`；`dumpsys battery set ac 1` 后 3 秒内退出，`reason=charging` |
| T18 | 接通电源解锁（起始已插电） | 通过 | 进入时已插电不立即退出；`battery unplug` 后收到断开广播；重新接入后退出，`reason=charging` |
| T19 | 设备所有者设置（干净设备） | 通过 | 应用内确认后，Shizuku 执行 `cmd device_policy set-device-owner ...` 返回 exit=0；`list-owners` 显示 `DeviceOwner` |
| T20 | 设备所有者设置（有账号设备） | 安全失败 | MuMu 上系统返回 `Not allowed to set the device owner because there are already some accounts on the device`，应用弹出可读错误，无崩溃，基础/Shizuku 增强继续可用 |
| T21 | 设备所有者锁任务生效 | 通过 | 进入后 `mLockTaskModeState=LOCKED`；依次注入 Home、APP_SWITCH、Back、音量键后 top 仍为 `.FakeOffActivity` |
| T22 | 电源键（设备所有者模式） | 通过 | 第一次 KEYCODE_POWER：`mWakefulness=Asleep`；第二次：`Awake`，`mCurrentFocus=...FakeOffActivity`、`isKeyguardShowing=false`，top 仍为 FakeOffActivity；屏幕亮度日志显示 override 到 0.0 |
| T23 | 电源键（无设备所有者） | 通过 | 休眠/唤醒后 `mCurrentFocus=...FakeOffActivity`、`isKeyguardShowing=false` |
| T24 | 完全静音（进入后） | 通过 | 修正后进入 3 秒时 `mInterruptionFilter=3`（NONE）、`mZenMode=ZEN_MODE_NO_INTERRUPTIONS`；`settings global zen_mode=2` |
| T25 | 退出后恢复 | 通过 | 退出日志含 `Audio snapshot restored`；`mInterruptionFilter=1`、`mZenMode=ZEN_MODE_OFF`、`zen_mode=0`；音量/响铃恢复快照 |
| T26 | 设备所有者移除 | 通过 | 应用内二次确认后，`cmd device_policy list-owners` 返回 `no owners`；界面回到未启用状态 |
| T27 | 无任何可选权限的基础模式 | 通过 | 进入前提示静音/防返回缺项；选“仍然进入”后可伪装，Back/音量/点击行为正常，3 次快速点击可退出；日志 `dnd=false, zeroStreams=5/7`，退出快照恢复 |
| T28 | 后台任务继续运行 | 通过 | 伪装期间独立 Android shell 心跳继续输出 `BG_APP_TICK_...`（覆盖进入前后多秒）；7 秒后仍为黑屏前台 |
| T29 | 无 root 声明 | 通过 | manifest 未申请 root 相关权限；Shizuku 的 `getUid` 语义为 shell（2000），不是 root |

## 测试期间发现并修复的问题

1. **Shizuku 拉回命令被 `exported=false` 拦截**  
   - 现象：`am start -n com.deepseek.fakeoff/.FakeOffActivity` 返回 `Permission Denial ... not exported`。  
   - 修复：将 `FakeOffActivity` 设为 `exported=true`，由 `onCreate` 的 `SessionStore.active` 检查保护；没有活动会话时启动会立刻 `finish()`，不会进入黑屏。  
   - 复测：只撤销悬浮窗时，Shizuku 的 `am start` 成功把当前任务带到前台。

2. **Android 12 上修改音量后 DND 被系统重新关闭**  
   - 现象：先设 DND=NONE，再批量 `setStreamVolume(...,0)`，系统的 vol.Events 记录 `zen_mode_changed off`，导致铃声/闹钟可能恢复响铃。  
   - 修复：先设置静音模式并压低所有可写音量流，**最后**设置 DND=NONE；读取回显不是 NONE 时，如果 Shizuku 可用，则以 shell 的 `cmd notification set_dnd none` 兜底。快照中记录兜底标记，退出时同样恢复。  
   - 复测：进入 3 秒后 filter=3、zen=2；退出后恢复为 filter=1、zen=OFF。 

3. **双键长按被先到阈值的单键抢先触发**  
   - 现象：同时按下上、下键 1.5 秒，退出原因是 `volume_up` 而不是 `volume_both`。  
   - 根因：上键比下键早约 68 ms 到达阈值，`when` 先命中单键分支。  
   - 修复：当两键都处于按下状态且启用了“双键长按”时，必须等两键都达到 1.2 秒才允许解除；不再用单键提前放行。  
   - 复测：同一次注入后退出原因变为 `volume_both`。

4. **休眠/亮屏时重复 reassert**  
   - 现象：灭屏、亮屏、窗口焦点变化期间日志出现多次重复 `am start`。  
   - 修复：Activity `onPause` 清 `SessionRuntime.fakeOffActivityResumed`；Service 在屏幕未交互或黑屏 Activity 已 resumed 时跳过 reassert。  
   - 复测：最终一次电源键循环日志只出现 `Reassert skipped; display is not interactive` 和 `Reassert skipped; black Activity is already resumed`，没有重复拉起。

5. **Android Lint 发现最低 API 问题**  
   - 现象：`android:windowLightNavigationBar` 需要 API 27，而 minSdk 26。  
   - 修复：移除主题中的该 XML 项；代码使用 `WindowInsetsControllerCompat` 显式设置外观。  
   - 复测：`lintRelease` 成功，0 错误。

## 关键原始证据（节选）

### 双键修复后

```text
FakeOffActivity: Volume UP action=0 at=539449
FakeOffActivity: Volume DOWN action=0 at=539527
FakeOffExit: Unlocking fake-off: reason=volume_both
FakeOffAudio: Audio snapshot restored
```

### 最终版增强模式冒烟测试

```text
active: topResumedActivity=ActivityRecord{... com.deepseek.fakeoff/.FakeOffActivity ...}
mLockTaskModeState=LOCKED
power sleep: mWakefulness=Asleep
power wake: mWakefulness=Awake
mCurrentFocus=Window{... com.deepseek.fakeoff/com.deepseek.fakeoff.FakeOffActivity}
isKeyguardShowing=false
after 3 taps: topResumedActivity=ActivityRecord{... com.deepseek.fakeoff/.MainActivity ...}
mLockTaskModeState=NONE
mInterruptionFilter=1
mZenMode=ZEN_MODE_OFF
FakeOffExit: Unlocking fake-off: reason=tap
FakeOffAudio: Audio snapshot restored
```

### 最终构建与静态检查

```text
> Task :app:lintRelease
> Task :app:testReleaseUnitTest
> Task :app:assembleRelease
BUILD SUCCESSFUL
lint issues total=16 errors=0 warnings=16
tests=5 failures=0 errors=0   (UnlockConfigTest)
tests=5 failures=0 errors=0   (TapSequenceTrackerTest)
```

### 交付 APK

```text
dist/FakeOff-v1.0.0.apk  4807388 bytes
SHA-256: D3CBC8E505390DC029B8D635A0BF9853755B591C1E7EB8A3241AAD5B20345DE0
apksigner: Verifies (APK Signature Scheme v2: true)
zipalign -c 4: Verification succesful
```

## 未覆盖 / 未声称

- 未在实体手机上实测；不同厂商 ROM、安全补丁、锁屏密码、手势导航、折叠屏/多屏、蓝牙耳机、通话场景可能不同。
- 未在 Android 13、14、15 上做端到端实测；已按 `targetSdk 35` 编译，FGS 类型、通知权限和窗口 Insets 均有分支处理，但真实系统版本需自行验证。
- 未逐一测试所有第三方音视频/通话应用；已测的是系统 DND/音量流状态、进程与独立后台任务不被停止。
- 未测试在已设置 PIN/图案/密码锁屏的实体机上的亮屏表现；AOSP 测试设备的锁屏处于系统默认禁用状态。 
- 无法阻止长按电源键强制重启、硬件断电或厂商特权系统界面；不是真正的硬件关机。
- 未做第三方安全审计；这是一个本地自用工具。

## 复现方式（概要）

1. 安装 Release APK。
2. 启动 AOSP Android 12 模拟器；用 ADB 把 Shizuku 的 `libshizuku.so` 启动后，在应用内完成 Shizuku 授权。
3. 安装/启动 Shizuku 13.6.0；在应用首页点 Shizuku 行授权并自动授予 DND/悬浮窗。
4. 点“设备所有者锁任务 → 启用 → 启用”，确认 `cmd device_policy list-owners`。
5. 用 `adb shell input tap` 测快击；用 root 执行 `/dev/input/event1` 的 EV_KEY 115/114 按下、延时、再起来模拟长按；用 `dumpsys battery unplug` / `set ac 1` 模拟充电；用 `input keyevent 26` 模拟电源键。
6. 通过 `dumpsys activity activities`、`dumpsys window`、`dumpsys power`、`dumpsys notification`、`logcat -s FakeOff...` 与 UI dump 交叉验证。

---

## v1.1.0 真机反馈修复与复测

### 用户真机反馈

用户截图显示 `未能启用设备所有者`，系统原文为 **`onCommand block shell`**；同时用户报告按电源键熄屏、再亮屏后出现系统锁屏，而不是伪关机黑屏。

### 根因

1. **`onCommand block shell`**：v1.0.0 通过 `cmd device_policy set-device-owner` 激活。部分小米/Redmi/POCO 的 HyperOS/MIUI 安全策略会拦截 shell 用户的 `cmd` 命令处理入口（`onCommand`），所以尽管 Shizuku 已有 shell 权限，仍被厂商拦下。独立 `dpm` 二进制直接调用 binder API，是另一条入口。
2. **亮屏露出系统锁屏**：Android 原生的 `setShowWhenLocked(true)` 在 MIUI/HyperOS 上还要经过一个厂商专属的「锁屏显示」权限；该权限默认对第三方应用关闭，系统没有公开读取 API，只能在「应用设置 → 应用信息 → 其他权限/权限管理」里手动允许。v1.0.0 未提示这个开关。

### v1.1.0 修改

- `ShizukuManager.provisionDeviceOwner()` 改为按顺序尝试：
  1. `dpm set-device-owner <component>`
  2. `dpm set-device-owner --user 0 <component>`
  3. `cmd device_policy set-device-owner --user 0 <component>`
  4. `cmd device_policy set-device-owner <component>`
  5. `cmd device_policy set-device-owner --device-owner-only <component>`
  - 一旦检测到 `isDeviceOwnerApp == true` 立即停止并配置 `setLockTaskPackages` / `LOCK_TASK_FEATURE_NONE`。
  - 系统若明确返回“已有账号 / 不允许设置设备所有者”，则停止后续重复尝试；失败弹窗显示每一条命令和原始输出。
  - `dpm` 不存在（如 MuMu 精简镜像）时会自动回退到 `cmd`。
- 新增 `MiuiCompat`：根据 `Build.MANUFACTURER/BRAND/DISPLAY/INCREMENTAL` 识别小米家族（Xiaomi/Redmi/POCO/HyperOS/MIUI）；提供 3 个有序 Intent：当前 MIUI 权限编辑器、旧权限编辑器、系统应用详情页。
- `MainActivity` 新增（仅小米家族可见）：
  - 「锁屏显示（小米/Redmi/POCO 必开）」权限行；
  - 点“进入伪关机”时的「先开启系统“锁屏显示”权限」对话框，含「打开权限页」「我已开启，继续」「取消」；
  - 将用户确认状态保存到本地 `fakeoff_ui/miui_lock_ack`（只是“用户已确认”，不是自动检测）；确认后帮助文案不再将锁屏显示列为缺项；
  - 使用须知与失败弹窗文案补充厂商限制说明。
- 版本：`versionCode=2`，`versionName=1.1.0`。

### v1.1.0 实测

环境：重新安装到 F 盘的 AOSP Android 12 模拟器（`sdk_phone64_x86_64`，640×1280，density 240）以及小米身份识别的 MuMu Android 12；Shizuku 13.6.0。**没有实体 HyperOS 测试机，MIUI 的真实权限开关需用户在真机上确认。**

| 测试 | 结果 | 证据 |
| --- | --- | --- |
| 构建与安装 | 通过 | Gradle `BUILD SUCCESSFUL`；`versionName=1.1.0`、`versionCode=2`；APK 以同一发布密钥 v2 签名，可覆盖安装 v1.0.0 |
| 单元测试 | 13/13 通过 | 新增 `MiuiCompatTest` 2 项、`ShizukuManagerCommandsTest` 1 项；JUnit failures=0 errors=0 |
| Android Lint | 0 错误，16 警告 | `lintRelease` 成功 |
| AOSP：Shizuku 授权后自动补全权限 | 通过 | 日志 `cmd notification allow_dnd ... exit=0`、`cmd appops set ... SYSTEM_ALERT_WINDOW allow exit=0` |
| AOSP：设备所有者（新 dpm 优先） | 通过 | 日志 `cmd=[dpm set-device-owner com.deepseek.fakeoff/.admin.FakeOffAdminReceiver] exit=0 out=Success: Device owner set to package ...`；`cmd device_policy list-owners` 显示 `DeviceOwner` |
| AOSP：设备所有者 + 电源键 + 5 连点 | 通过 | 进入 `LOCKED`；休眠 `Asleep`，亮屏 `Awake` 后 `mCurrentFocus=...FakeOffActivity`、`isKeyguardShowing=false`；5 连点后回 `MainActivity`、`mLockTaskModeState=NONE`；DND 恢复 `mInterruptionFilter=1` |
| MuMu（Xiaomi 身份）：MIUI 引导出现 | 通过 | 首页帮助变为“尚未就绪：锁屏显示（系统需手动允许）”；点进入出现「先开启系统“锁屏显示”权限」弹窗 |
| MuMu：权限页 Intent 回退 | 通过 | 点「打开权限页」后 top 为 `com.android.settings/.applications.InstalledAppDetails`（MuMu 无 MIUI 权限编辑器，回退到应用详情页） |
| MuMu：确认后进入与解除 | 通过 | 返回点「我已开启，继续」后进入 `.FakeOffActivity`；5 连点后 `reason=tap` 并恢复；首页缺项消失 |
| 真实 HyperOS/MIUI 的「锁屏显示」允许与 dpm 结果 | **未实测（等待用户真机验证）** | 模拟器无法复现真实 MIUI 权限拦截；若 dpm 也被该机型拦截，需按 `FIX-v1.1.0` 文档使用电脑 ADB 或进一步放弃设备所有者模式 |

### v1.1.0 交付 APK

```text
dist/FakeOff-v1.1.0.apk  4811868 bytes
SHA-256: 9ECD29D0AFF17CB141A961103A124421C315E58C759AB69403FABEF9AD7D37EC
apksigner: Verifies (APK Signature Scheme v2: true)
```

---

## v1.2.0 中英双语国际化

### 目标

之前所有界面文案都是写死在 Kotlin 代码里的简体中文，不会随系统语言变化。v1.2.0 改为：

- 默认字符串资源（`values/strings.xml`）为**英文**，用于英文及未提供翻译的其他语言；
- `values-zh/strings.xml` 为**简体中文**，中文系统自动显示中文；
- 应用内「应用语言 / App language」可选跟随系统、English、简体中文，并记住选择。

### 实现

- 将 `MainActivity` 中原有的中文标题、开关文案、权限状态、对话框、Toast、操作按钮等全部迁移为资源键；动态的“当前解除方式”和退出原因由语言无关的 `UnlockPart` / `ExitReasons` 映射到本地化字符串。
- `FakeOffGuardService` 的前台通知标题/正文、通知渠道名/描述改为资源；`ShizukuManager` 的错误信息改为通过 `Context.getString` 输出。
- `UnlockConfig` 不再包含中文描述/摘要函数，新增与语言无关的 `UnlockPart` 和 `parts()`；对应单元测试改为验证手势顺序与数量，不再依赖中文文本。
- `AndroidManifest.xml`：`android:localeConfig` 指向 `res/xml/locales_config.xml`（en、zh-CN）；并加入 AppCompat 的 `AppLocalesMetadataHolderService`（`autoStoreLocales=true`）以在 Android 12 及以下保存应用内语言选择。
- 主界面权限卡片新增「应用语言 / App language」行；使用 `AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(...))` 切换语言并重建界面。
- 版本升至 `versionCode=3`、`versionName=1.2.0`。

### 实测

环境：MuMu Android 12（系统语言中文），使用最终 v1.2.0 APK；无实体 Android 16 设备可用。

| 测试 | 结果 |
| --- | --- |
| Debug/Release 构建 | 通过；`BUILD SUCCESSFUL`；APK 4,908,812 字节 |
| 单元测试 | 13/13 通过；`UnlockConfigTest`、`TapSequenceTrackerTest`、`MiuiCompatTest`、`ShizukuManagerCommandsTest` 均无失败 |
| Android Lint release | 成功，0 错误，18 个警告（未使用资源、PluralsCandidate、主题提示、原有 Wakelock 等非阻断项） |
| 中文系统默认启动 | 通过；应用名/标题/首页说明/权限行/使用须知均为简体中文 |
| 应用内选择 English 后重建 | 通过；标题 `Fake Off`、`Exit gestures`、`Enter fake-off`、`Hold Volume Up`、`Silence · Ready`、`Guard · Ready`、`Shizuku · Off` 等英文正常显示；截图见 `docs/screenshots/dashboard-en.png` |
| 英文界面下的权限/帮助弹窗 | 通过；点击 Shizuku 行的 `Open` 弹出 `Shizuku service is not running` 英文对话框，按钮 `Cancel` / `Open Shizuku` |
| 英文界面下核心流程 | 通过；点击 `Enter fake-off` 进入 `.FakeOffActivity`，快速点击 5 次后退出，`reason=tap`，回到英文主界面 |
| 英文选择持久化（Android 12） | 通过；`am force-stop` 后重新启动，仍是英文主界面（AppCompat autoStoreLocales 生效） |
| 切回简体中文 | 通过；应用内选择「简体中文」后界面立即恢复中文 |
| 切回跟随系统 | 通过；选择“跟随系统”后语言行显示“跟随系统语言”，中文系统下显示简体中文 |
| 应用名与资源 | `aapt dump badging` 显示 `versionCode=3`、`versionName=1.2.0`；APK 包含 en 与 zh 资源；默认 `Fake Off`，中文系统为「息屏伪装」 |
| SHA-256 / 签名 | `ECDF95A5E758A2480BAF1EE378778895A27B0501870D1C4465CC1431068B18C1`；`apksigner verify` 的 v2 签名通过；`zipalign -c -v 4` 成功 |

### 边界与未覆盖

- 仅用 Android 12 模拟器实测了语言切换和持久化；Android 13–16 的系统级“应用语言”页面、真实 Android 16 的字体/窗口适配没有实体机验证。
- 默认语言为英文；非中文/英文系统语言也回退到英文。`values-zh` 会让所有中文变体（简体/繁体地区）显示简体中文，没有单独做繁体中文翻译。
- 英文长文案在特别窄的屏幕上会自然换行；已把状态芯片缩写为 `Guard` / `On` / `Off` 以避免截断。测试设备为横屏 1600×900，未对所有竖屏尺寸做截图回归。
- v1.2.0 未改变 iQOO OriginOS 的系统开关策略：锁屏控制中心、指纹光圈/动画仍需用户手动设置，见 `docs/iQOO-OriginOS-手动设置教程.md`。

### v1.2.0 交付 APK

```text
dist/FakeOff-v1.2.0.apk  4908812 bytes
SHA-256: ECDF95A5E758A2480BAF1EE378778895A27B0501870D1C4465CC1431068B18C1
```
