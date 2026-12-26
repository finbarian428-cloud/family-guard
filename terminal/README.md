# 学伴守护小终端固件 v2.3

可选桌面小终端的固件：**学伴状态显示 + 小智语音助手双功能**。

- 硬件：微雪 ESP32-S3-Touch-LCD-3.5（16MB Flash / 8MB PSRAM，竖屏 320×480 安装）
- 基础：[xiaozhi-esp32](https://github.com/78/xiaozhi-esp32) v2.6.1（MIT，见 `LICENSE-xiaozhi-MIT.txt`）
- 配套 App：学伴守护 v1.4.2 以上（推荐 v1.4.7），监控端打开“设置 → 通知与提醒 → 小终端显示”后，手机把加密状态摘要推给终端。没有终端不影响 App 任何功能。

## 功能

- 学伴主页：每台被监控设备一张卡——设备名+电量、正在用的应用、已用时长（或离线多久）、黑/白名单拦截模式、同屏应用
- 设备详情页：应用+已用时长、同屏应用、今日用量、最常用 3 个应用、拦截模式，可上下滑动
- 报警：黑名单/规则拦截等触发横幅+响铃，报警记录可查
- 终端上发提醒、关闭当前应用（关闭前二次确认，系统应用不能关，每次执行记入监控端日志）
- 小智语音助手：喊“你好小智”唤醒对话，对话时屏幕底部有“退出”按钮
- USB 供电时常亮，不自动变暗/关机，适合长期桌面摆放

## 文件

| 路径 | 说明 |
|---|---|
| `刷机说明.md` | 固件文件用途、烧录地址、配网步骤、校验 |
| `更新日志.md` | v2.3 更新说明（功能级） |
| `技术说明.md` | 给开发：基线、改动原因、配置项、诊断日志、已知问题 |
| `src/main/xueban/` | 学伴模块完整源码（`xueban.cc` / `xueban.h`） |
| `patches/xiaozhi-esp32.patch` | 相对上游 xiaozhi-esp32 v2.6.1（commit `275a7076`）的全部改动 |
| `sdkconfig.reference` | 本次构建的 sdkconfig 参考 |
| `LICENSE-xiaozhi-MIT.txt` | 上游 xiaozhi-esp32 的 MIT 许可证声明 |

固件二进制在仓库 Releases 的 `terminal-v2.3` 里：整包镜像 `xueban-xiaozhi-v2.3-merged.bin`（烧 0x0）和仅 App 的 `xueban-xiaozhi-v2.3-app.bin`（烧 0x20000，保留 WiFi/家庭码）。

## 从源码构建

```bash
git clone https://github.com/78/xiaozhi-esp32.git && cd xiaozhi-esp32
git checkout 275a70764fb24fb7c9bd0e2aee5112d51a313902
git apply /路径/terminal/patches/xiaozhi-esp32.patch
cp -r /路径/terminal/src/main/xueban main/xueban
# 按 技术说明.md 的关键项准备 sdkconfig（可参考 sdkconfig.reference）
idf.py set-target esp32s3
idf.py build
```

镜像必须 DIO 模式（`--flash-mode dio --flash-size 16MB --flash-freq 80m`），详见 `技术说明.md`。
