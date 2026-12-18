# Fake Off

**English** · [简体中文](README.zh-CN.md) · [日本語](README.ja.md) · [Latina](README.la.md)

Make an Android phone look powered off without turning it off.  
The apps keep running; only your chosen exit gesture brings the screen back.

[**Download APK**](dist/FakeOff-v1.2.0.apk) · [Shizuku 13.6.0](dist/Shizuku-v13.6.0.apk) · [Detailed test report](docs/TEST-REPORT.md)

Android 8.0+ · No root required · v1.2.0 · App UI: English / 简体中文 · Docs: EN / 中文 / 日本語 / Latina

![Fake Off dashboard](docs/screenshots/dashboard-en.png)

## What it does

- **Looks off, stays alive.** Pure black screen, brightness 0. Normal taps, Back and volume keys do nothing.
- **Apps keep running.** Fake Off does not stop, freeze or disable other apps.
- **You choose the way out.** Enable one or more exit gestures; the app never lets you disable the last one.
- **Optional extras.** Total silence with Do Not Disturb access; automatic return after Home/Recents with Shizuku; strongest guard with Device owner lock task.

## Quick start — 4 steps

1. **Install.** Open [`FakeOff-v1.2.0.apk`](dist/FakeOff-v1.2.0.apk) on your Android phone and allow installation from this source if asked.
2. **Choose exit gestures.** Open **Fake Off → Exit gestures**. Defaults: **tap 5×** or **hold both volume keys for 1.2 s**.
3. **Enter.** Tap **Enter fake-off**. The screen turns black immediately. Apps and downloads keep working.
4. **Exit.** Tap the black screen 5 times quickly (gaps ≤ 0.8 s), or use another gesture you enabled.

![Exit gestures quick reference](docs/screenshots/guide-exit.png)

*Tap count is adjustable from 2 to 10. Long-press threshold: 1.2 s. Charging exit works when the phone goes from unplugged to plugged in.*

## Protect it (recommended)

| Enhancement | What it adds | How to enable |
| --- | --- | --- |
| **Show on lock screen** (vendor permission) | Pressing Power wakes to the black screen instead of the system lock screen | App info → Permissions → allow **Show on lock screen** (Xiaomi: Other permissions). Also allow background pop-ups if present. |
| **Shizuku enhancements** | Fills in DND + overlay permissions, pulls blackout back after Home/Recents | Start Shizuku → in Fake Off tap **Shizuku enhancements → Authorize** → tap **Connected/Auto-grant** |
| **Do Not Disturb & silence** | Mutes media, ringtones, alarms and notifications while active; restores on exit | Tap **Auto-grant** with Shizuku, or Settings → Notifications → DND access → Fake Off |
| **Anti-exit protection** | Overlay permission / Shizuku guard returns the black screen automatically | Included in Shizuku Auto-grant; otherwise allow “Display over other apps” |
| **Device owner lock task** (optional) | Blocks Home, Recents, status bar and power menu during blackout | Requires Shizuku. Tap **Device owner lock task → Enable**. May be refused by the phone. Tap **Remove** before uninstalling. |

![Permissions and enhancements](docs/screenshots/permissions-en.png)

## Phone-specific manual settings

### iQOO / vivo — OriginOS

These are **global system switches**; Fake Off does not toggle them automatically. Re-enable them after fake-off if you want them back.

- **Lock screen:** App info → Permissions → allow **Show on lock screen**.
- **Control Center / status bar on lock screen:** Settings → System management → Control Center → turn off **“Open Control Center from the lock screen”**.
- **Fingerprint glow:** Settings → Fingerprint, Face & Password → Fingerprint → turn off **“Show fingerprint icon when screen off”** (or choose “only when screen is on”). Also set fingerprint animations to none/minimal, and turn off Raise to wake if your hand triggers the glow.
- More detailed Chinese walkthrough: [iQOO / OriginOS manual guide](docs/iQOO-OriginOS-手动设置教程.md).

### Xiaomi / Redmi / POCO — MIUI / HyperOS

Allow **Show on lock screen** under the app's Other permissions. Version 1.2.0 shows a prompt with an **Open permission page** button when this is still unset.

## Limits — read before use

- **Not a hardware power-off.** The display stays on at brightness 0, showing pure black. It looks off on OLED; LCD may still glow faintly.
- **Power is not intercepted at hardware level.** An app cannot block a forced reboot by holding Power or hardware power-off. Without the vendor lock-screen permission, the system lock screen may appear on wake.
- **Full silence needs DND access.** Without it, only some audio streams can be muted. Do not use total silence if you must receive emergency calls or rely on an alarm.
- **Compatibility.** End-to-end tests used Android 12 emulators; Android 16 and vendor ROMs can behave differently. Try every exit gesture on your phone first.
- **Privacy.** No network permission, no analytics, no account. Settings stay on the device.

## Author

**jini** — original author

- Bilibili: <https://m.bilibili.com/space/1496928901>
- QQ group: **1138144861**
- Discord: <https://discord.gg/Qv9WNzg3t>

## Project notes

- APK: `FakeOff-v1.2.0.apk` · SHA-256 `ECDF95A5E758A2480BAF1EE378778895A27B0501870D1C4465CC1431068B18C1`
- License: MIT (see [LICENSE](LICENSE)).
- Shizuku is optional, unmodified official v13.6.0, Apache-2.0; see [its license](dist/Shizuku-LICENSE.txt).
- Build: the private signing key is not in this repository. Put your own keystore at `keystore/fakeoff-release.jks` (alias `fakeoff`) or edit `app/build.gradle.kts` signing config, then run `gradle :app:testReleaseUnitTest :app:assembleRelease` with JDK 17+ and Android SDK 35.
