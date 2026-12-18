# Fake Off

[English](README.md) · [简体中文](README.zh-CN.md) · [日本語](README.ja.md) · **Latina**

Telephonum Android ostendit quasi exstinctum sit, re vera autem non exstinguitur.  
Applicationes in fundo currunt; tantum gestus quem elegeris blackout finit.

[**APK descende**](dist/FakeOff-v1.2.0.apk) · [Shizuku 13.6.0](dist/Shizuku-v13.6.0.apk) · [Relatio probationis](docs/TEST-REPORT.md)

Android 8.0+ · radice (root) non opus est · v1.2.0 · Interfacies: English / 简体中文 · Documenta: EN / 中文 / 日本語 / Latina

![Fake Off — pagina prima](docs/screenshots/dashboard-en.png)

## Quid faciat

- **Ut exstinctum apparet, sed operatur.** Screen niger, claritas 0. Tactus ordinarii, clavis retro et claves soni nihil faciunt.
- **Applicationes in fundo non sistuntur.** Aliae applicationes non clauduntur, non suspenduntur, non vetantur.
- **Exitum tu eligis.** Plures modos exeundi simul activare potes; saltem unus semper remanet.
- **Auxilia ad libitum.** Silentium totale cum licentia notificationis; reditus automaticus per Shizuku; custodia fortissima cum Device owner.

## Quattuor gradus

1. **Installa.** Aperi [`FakeOff-v1.2.0.apk`](dist/FakeOff-v1.2.0.apk) in telephono Android et, si rogatur, installationem ex hoc fonte permitte.
2. **Elige gestus exeundi.** Aperi **Fake Off → Exit gestures**. Praepositi: **quinquies celeriter tange** aut **utrosque claves soni simul 1.2 secundis tene**.
3. **Intra.** Preme **Enter fake-off**. Screen statim niger fit; applicationes et files descensae pergunt.
4. **Exi.** Tange screen nigrum quinquies celeriter (spatium inter tactus ≤ 0.8 s), aut alium gestum activatum adhibe.

![Modi exeundi — brevis tabula](docs/screenshots/guide-exit.png)

*Numerus tactuum inter 2 et 10 mutari potest. Longa pressio: 1.2 secundae. Exitus per electricitatem solum cum telephonum ex non-currente ad currentem transit.*

## Munimen addere (commendatur)

| Auxilium | Quid addat | Quomodo activetur |
| --- | --- | --- |
| **Show on lock screen** (licentia fabricae) | Clavis potentiae screen nigrum ostendit, non screen principalem systematis | App info → Permissions → **Show on lock screen** permitte (Xiaomi: Other permissions). Etiam pop-up in fundo permitte, si adest |
| **Shizuku enhancements** | Licentias notificationis et overlay complet; post Home/Recents screen nigrum reducit | Shizuku incipe → in Fake Off **Shizuku enhancements → Authorize** → **Connected** preme |
| **Do Not Disturb & silence** | Dum activum est, sonum mediorum, anuli, alarma et notificationes tollit; exitu restituit | **Auto-grant** per Shizuku, aut Settings → Notifications → DND access → Fake Off |
| **Anti-exit protection** | Licentia overlay aut custos Shizuku screen nigrum sponte reducit | In Auto-grant Shizuku inest; aliter “Display over other apps” permitte |
| **Device owner lock task** (ad libitum) | Dum blackout est, Home, Recents, statum superiorem et menu potentiae vetat | Shizuku requirit. **Device owner lock task → Enable** preme. Telephonum negare potest. Ante deinstallationem **Remove** preme |

![Licentiae et auxilia](docs/screenshots/permissions-en.png)

## Notationes manuales pro fabricis

### iQOO / vivo — OriginOS

Hi sunt **commutatores totius systematis**; Fake Off eos sponte non mutat. Si post exitum eos iterum vis, manu reactiva.

- **Show on lock screen:** App info → Permissions → **Show on lock screen** permitte.
- **Control Center in screen principali:** Settings → System management → Control Center → **“Open Control Center from the lock screen”** claude.
- **Lux indicis digiti:** Settings → Fingerprint, Face & Password → Fingerprint → **“Show fingerprint icon when screen off”** claude (aut “only when screen is on” elige). Animationes digiti ad minimum aut nullas mitte; etiam “Raise to wake” claude, si manum admovens lucem excitat.
- Via sinica plenior: [iQOO / OriginOS manual guide](docs/iQOO-OriginOS-手动设置教程.md).

### Xiaomi / Redmi / POCO — MIUI / HyperOS

In **Other permissions** applicationis **Show on lock screen** permitte. v1.2.0 nuntium ostendit cum **Open permission page**, si hoc nondum confirmatum est.

## Limites — ante usum lege

- **Non est vera exstinctio.** Screen lucet claritate 0 et nigrum monstrat. In OLED quasi exstinctum apparet; in LCD lux minima videri potest.
- **Clavis potentiae in strato ferreo non impeditur.** Applicationes vulgares non possunt vetare restitutionem coactam per longam pressionem potentiae nec exstinctionem ferream. Sine licentia fabricae screen principalis systematis in lumine apparere potest.
- **Silentium totale licentiam notificationis requirit.** Sine ea solum quidam canales soni muti fieri possunt. Noli silentium totale adhibere, si voces urgentes aut alarma tibi necessaria sunt.
- **Compatibilitas.** Probationes in emulatoribus Android 12 factae sunt; Android 16 et systemata fabricarum aliter agere possunt. Prius omnes modos exeundi in telephono tuo experire.
- **Privatum.** Nullum rete, nullum analytics, nullum nomen. Configurationes in ipso telephono manent.

## Auctor

**jini** — auctor originalis

- Bilibili: <https://m.bilibili.com/space/1496928901>
- Grex QQ: **1138144861**
- Discord: <https://discord.gg/Qv9WNzg3t>

## De projecto

- APK: `FakeOff-v1.2.0.apk` · SHA-256 `ECDF95A5E758A2480BAF1EE378778895A27B0501870D1C4465CC1431068B18C1`
- Licentia: MIT (vide [LICENSE](LICENSE)).
- Shizuku est ad libitum, officialis v13.6.0 immutatus, Apache-2.0; vide [licentiam](dist/Shizuku-LICENSE.txt).
- Aedificatio: clavis privata subscriptionis in repositorio non inest. Pone tuam `keystore/fakeoff-release.jks` (alias `fakeoff`) aut muta configurationem subscriptionis in `app/build.gradle.kts`, deinde cum JDK 17+ et Android SDK 35 curre `gradle :app:testReleaseUnitTest :app:assembleRelease`.
