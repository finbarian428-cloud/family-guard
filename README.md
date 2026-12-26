# 学伴守护 / FamilyGuard

**一台安卓设备，实时看另一台安卓设备正在用什么。**
**See what another Android device is using, in real time.**

![监控端首页](screenshots/01-monitor-home.jpg)

> 当前版本：App v1.4.7 / 小终端固件 v2.3
> Current version: App v1.4.7 / desktop terminal firmware v2.3
> 应用界面目前为简体中文；英文说明主要供开发者和海外用户了解项目。
> The app UI is currently in Simplified Chinese. The English section is for developers and international readers.

| 目录 | 内容 |
|---|---|
| [`app/`](app/) | 安卓 App 源码（监控端 + 被监控端，同一个 APK） |
| [`terminal/`](terminal/) | 可选桌面小终端固件源码（微雪 ESP32-S3-Touch-LCD-3.5，学伴状态显示 + 小智语音助手双功能） |
| [`screenshots/`](screenshots/) | 应用截图 |

下载：[Releases](../../releases) 里 `v1.4.7` 是 App 安装包，`terminal-v2.3` 是小终端固件。

---

## 中文说明

学伴守护是一款面向家庭的安卓家长守护工具。家长设备作为“监控端”，孩子设备作为“被监控端”；手机和平板都可以承担任一角色，一台监控端可以管理多台被监控端。

它解决的不是“事后统计用了多久”，而是“孩子现在到底在用什么”：当前应用、分屏、小窗、画中画以及可读取的浏览器网址，都会实时显示在家长设备上。

**小终端是可选配件**：一块摆在桌上或挂墙的小屏幕（ESP32），大字显示每台设备正在用什么、用了多久、电量和黑/白名单状态，黑名单拦截时响铃，还能直接在终端上发提醒、关闭当前应用；固件 v2.3 起同时是“小智”语音助手。终端的状态由监控端手机推送——在监控端“设置 → 通知与提醒”打开“小终端显示”开关即可。**没有终端，App 全部功能照常使用**；关掉开关，终端立即收不到状态、也不能发提醒/关闭应用。

### 功能

- 实时显示当前应用、已用时长、屏幕状态和电量
- 识别分屏、小窗、画中画中的多个可见应用
- 在可读取时显示浏览器当前网址或域名
- 远程关闭应用
- 远程息屏：管控页红色按钮点两下确认，孩子设备立刻黑屏锁屏（不是关机，按电源键可再打开）；锁屏方式可选第三方锁屏或系统双击锁屏
- 黑名单模式：拦截指定应用，包括分屏/小窗中的黑名单应用
- 白名单模式：只允许选定的学习应用
- 黑名单/白名单冲突提示与自动二选一
- 截图巡查：远程查看当前画面，按保留设置自动清理
- 实时画面（同一 Wi-Fi）：静默模式无弹窗约每秒一帧，高清模式共享整个屏幕、画面流畅，可横屏满屏观看；只走局域网、不保存
- 常用应用：黑/白名单里常用应用排在最前，长按可置顶
- 系统必需组件（桌面、系统界面、输入法、电话等）始终允许，不用选
- 全屏提醒：预设或自定义内容，孩子确认后返回回执
- 单应用每日/单次限时，孩子可申请延时
- 远程休息、番茄钟悬浮倒计时
- 每日简报与最近 7 天用量
- 关注应用、新安装应用提醒
- 扫码加入新设备；设置里可查看家庭码（输主密码）方便配对/终端配网
- 加密配置备份与恢复
- 密码保护、设备管理员防卸载、离线与尝试关闭提醒
- 局域网优先、互联网加密中转兜底
- 无需注册账号
- 可选桌面小终端：状态大字显示、拦截响铃报警、终端上发提醒/关闭应用（见 [`terminal/`](terminal/)）

### 截图

| 监控端首页 | 管控规则 | 每日简报 |
|---|---|---|
| ![监控端首页](screenshots/01-monitor-home.jpg) | ![管控规则](screenshots/02-control-rules.jpg) | ![每日简报](screenshots/03-daily-brief.jpg) |

### 快速开始

1. 在所有设备上安装同一个 APK（Releases 里的 `FamilyGuard-v1.4.7.apk`）。
2. 家长设备选择“监控端”，孩子设备选择“被监控端”。
3. 按应用内向导设置家庭码、主密码和设备名称；新设备也可以扫描监控端生成的配对二维码加入。
4. 在被监控端按分步向导开启使用情况访问、无障碍、通知和电池优化白名单，建议开启设备管理员防卸载。
5. 如系统限制后台运行，请开启自启动，并允许学伴守护后台运行/不受省电策略限制。
6. 回到监控端确认设备在线，并测试实时应用显示、关闭、提醒和截图巡查。
7. （可选）有小终端时：刷固件（见 [`terminal/刷机说明.md`](terminal/刷机说明.md)），配网填家庭码+主密码，再在监控端打开“小终端显示”。

详细说明见 [`app/使用说明.md`](app/使用说明.md) 和应用内“设置→使用说明”。

### 从源码构建 App

`app/build.sh` 用 aapt2 + javac + d8 手工构建（无 Gradle）。签名密钥不在仓库里：设置环境变量 `FG_KS_PASS`（你的 keystore 密码），可选 `FG_KEYSTORE` 指定 keystore 路径；文件不存在时脚本会生成新 keystore——这样签出的包不能覆盖升级官方 Release 包（官方包用作者密钥签名）。

### 权限说明

| 权限/能力 | 用途 |
|---|---|
| 使用情况访问 | 判断当前正在使用的应用 |
| 无障碍服务 | 发现窗口变化，识别分屏/小窗，退回桌面，显示提醒，截图巡查，远程息屏兜底 |
| 通知 | 显示守护状态，向家长发送离线和拦截提醒 |
| 电池优化白名单/自启动 | 防止系统杀掉守护服务 |
| 设备管理员 | 防止直接卸载；停用前需要家长密码验证；远程息屏锁屏 |
| 网络 | 局域网直连或互联网加密中转 |

### 隐私与连接

- 不需要注册账号，也没有作者运营的用户数据库。
- 同一 Wi-Fi 下优先局域网直连，不经过服务器。
- 异地使用时可通过互联网中转；消息使用由家庭码和密码派生的密钥加密，中转服务只能看到密文和必要的连接元数据。
- 可设置为“仅局域网”，完全不走互联网；代价是离开同一网络后无法远程查看。
- 截图只传到家长设备，并按应用内保留设置自动清理；家长主动保存到相册的截图除外。
- 小终端只收到加密的状态摘要（设备名、当前应用、时长、电量、黑/白名单状态、报警），不含截图；终端使用单独派生的钥匙，即使终端被拿走也不能伪造家长命令，主密码原文不存终端。
- 请只在自己有权管理的家庭设备上使用，并让孩子知道守护的存在。不要把家庭码、密码或孩子截图发到公开 Issue 中。

### 局限

- 仅支持安卓；截图巡查通常需要 Android 11 或以上。
- 不同品牌和系统版本的后台策略不同，需要按向导放行后台运行。
- 无法阻止关机、断网、恢复出厂设置、安全模式等系统级操作。
- 应用内部的小程序或网页内容不一定能被单独识别，可结合浏览器网址和截图巡查判断。
- 互联网中转依赖公共中转服务可用性；局域网直连不受影响。
- 小终端状态由监控端手机推送，手机关机或 App 被系统冻结时终端显示数据变旧。
- 应用界面目前只有简体中文。

### 捐赠

不设付费墙。应用“设置”中有“支持开发（自愿捐赠）”入口；捐赠完全自愿，不影响任何功能。

### 反馈问题

提交 Issue 时请提供：

- 设备品牌、型号和安卓版本
- 监控端与被监控端版本（以及终端固件版本，如有）
- 连接方式：局域网直连或互联网中转
- 复现步骤和预期结果
- 已遮挡隐私信息的截图或日志

不要提交家庭码、密码、配对二维码、孩子截图或其他个人隐私。

### 许可证

本项目以 GNU General Public License v3.0（GPL-3.0）开源，见 `LICENSE`。第三方组件：ZXing 以 Apache-2.0 授权，见 [`app/LICENSE-ZXing.txt`](app/LICENSE-ZXing.txt) 与 [`app/NOTICE-ZXing.txt`](app/NOTICE-ZXing.txt)；小终端固件基于 xiaozhi-esp32（MIT），见 [`terminal/LICENSE-xiaozhi-MIT.txt`](terminal/LICENSE-xiaozhi-MIT.txt)。

---

## English

FamilyGuard is an Android parental-guardian tool for families. A parent device acts as the **monitor**, and a child's device acts as the **monitored device**. Phones and tablets can take either role, and one monitor can manage multiple monitored devices.

Instead of only reporting screen time after the fact, FamilyGuard shows what the child is using **right now**: the foreground app, split-screen and floating windows, picture-in-picture, and the browser URL/domain when it can be read.

**The desktop terminal is an optional accessory**: a small ESP32 screen for the desk or wall that shows each device's current app, duration, battery, and blocklist/allowlist state in large type, rings on blocklist alerts, and can send a reminder or close the current app right from the terminal; firmware v2.3 also works as a Xiaozhi voice assistant. The terminal receives its status from the monitor phone — turn on "小终端显示" (terminal display) in the monitor's Settings. **Without a terminal, every app feature works as usual**; turning the switch off immediately stops the status feed and terminal commands.

### Features

- Real-time foreground app, session duration, screen state, and battery level
- Detection of multiple visible apps in split-screen, floating windows, and picture-in-picture
- Browser URL/domain reporting when readable
- Remote app closing
- Remote screen-off: double-tap the red button on the control page to lock the child's device instantly (not a shutdown; the power button wakes it), with a choice of third-party lock or system double-tap-to-lock
- Blocklist mode, including blocked apps hidden in split-screen or floating windows
- Allowlist mode for approved learning apps only
- Conflict prompts so an app cannot remain on both lists
- On-demand screenshot check with automatic retention cleanup
- Live view on the same Wi-Fi: silent mode (~1 fps, no prompt) or HD whole-screen sharing with landscape fullscreen viewing; LAN-only, never saved
- Frequent apps pinned first in blocklist/allowlist pickers
- Essential system components (launcher, system UI, input method, phone) always allowed
- Full-screen reminders with acknowledgement receipts
- Per-app daily/session limits and child extension requests
- Remote rest breaks and a Pomodoro timer with a floating countdown
- Daily report and 7-day usage trend
- Watched-app and newly installed app alerts
- QR-code pairing for new devices; view the family code in Settings (main password required) for pairing/terminal setup
- Encrypted configuration backup and restore
- Password protection, device-admin uninstall protection, offline and tamper alerts
- LAN-first transport with encrypted internet relay fallback
- No account required
- Optional desktop terminal: large-type status, alert ringing, reminder/close from the terminal (see [`terminal/`](terminal/))

### Screenshots

| Monitor home | Control rules | Daily report |
|---|---|---|
| ![Monitor home](screenshots/01-monitor-home.jpg) | ![Control rules](screenshots/02-control-rules.jpg) | ![Daily report](screenshots/03-daily-brief.jpg) |

### Quick start

1. Install the same APK (`FamilyGuard-v1.4.7.apk` from Releases) on every device.
2. Choose **monitor** on the parent device and **monitored device** on the child's device.
3. Follow the in-app wizard to set a family code, main password, and device name. New devices can also join by scanning a pairing QR code from an existing monitor.
4. On the monitored device, enable Usage Access, Accessibility, notifications, and battery-optimization exemption. Device-admin uninstall protection is recommended.
5. If the ROM restricts background apps, allow autostart and unrestricted background activity for FamilyGuard.
6. Return to the monitor, confirm the device is online, and test live app reporting, remote closing, reminders, and screenshot check.
7. (Optional) With a terminal: flash the firmware (see [`terminal/刷机说明.md`](terminal/刷机说明.md)), enter the family code + main password during provisioning, then enable terminal display on the monitor.

### Building the app

`app/build.sh` builds with aapt2 + javac + d8 (no Gradle). The signing key is not in this repo: set `FG_KS_PASS` to your keystore password (and optionally `FG_KEYSTORE` for its path); if the file does not exist the script generates a new keystore, whose APK cannot upgrade over the official release build.

### Permissions

| Permission/capability | Purpose |
|---|---|
| Usage Access | Detect the app currently in use |
| Accessibility | Detect window changes and split/floating windows, return to Home, show reminders, capture screenshot checks, fallback screen lock |
| Notifications | Show guardian status and send offline/blocking alerts to the parent |
| Battery exemption/autostart | Prevent the system from killing the guardian service |
| Device Admin | Prevent direct uninstall; disabling it requires the parent password; remote screen lock |
| Network | LAN direct connection or encrypted internet relay |

### Privacy and transport

- No account is required, and there is no author-operated user database.
- Devices on the same Wi-Fi connect directly over the LAN whenever possible.
- For remote use, messages can pass through an internet relay. Payloads are encrypted with a key derived from the family code and password; the relay can see ciphertext and necessary connection metadata, not app names, reminder text, or screenshot contents.
- A LAN-only mode is available. It avoids internet relay entirely, but remote viewing will not work outside the local network.
- Screenshot checks are sent to the parent device and cleaned up according to the in-app retention setting, unless the parent explicitly saves one to the gallery.
- The terminal only receives an encrypted status summary (device name, current app, duration, battery, blocklist/allowlist state, alerts) — no screenshots. It uses a separately derived key, so a taken terminal cannot forge parent commands, and the main password itself is never stored on it.
- Use FamilyGuard only on family devices you are authorized to manage, and make sure the child knows it is installed. Never post family codes, passwords, pairing QR codes, or screenshots of a child in public issues.

### Limitations

- Android only. Screenshot check generally requires Android 11 or later.
- Background behavior varies by manufacturer and ROM; follow the in-app setup guidance.
- FamilyGuard cannot prevent power-off, network disconnection, factory reset, Safe Mode, or other system-level actions.
- Mini-programs and web content inside another app may not be identified separately.
- Internet relay depends on the availability of public relay services; LAN direct mode is unaffected.
- Terminal status is pushed by the monitor phone; if the phone is off or the app is frozen by the system, the terminal shows stale data.
- The app UI is currently Simplified Chinese only.

### Donations

No paywall. The app's Settings page contains an optional donation entry. Donating is entirely voluntary and does not unlock or affect any feature.

### Reporting issues

Please include:

- Device manufacturer, model, and Android version
- Monitor and monitored-device app versions (and terminal firmware version, if any)
- Transport mode: LAN direct or internet relay
- Steps to reproduce and expected behavior
- Screenshots or logs with private information removed

Do not include family codes, passwords, pairing QR codes, screenshots of a child, or other private information.

### License

This project is licensed under the GNU General Public License v3.0 (GPL-3.0); see `LICENSE`. Third-party components: ZXing is Apache-2.0 (see [`app/LICENSE-ZXing.txt`](app/LICENSE-ZXing.txt) and [`app/NOTICE-ZXing.txt`](app/NOTICE-ZXing.txt)); the terminal firmware is based on xiaozhi-esp32 (MIT, see [`terminal/LICENSE-xiaozhi-MIT.txt`](terminal/LICENSE-xiaozhi-MIT.txt)).
