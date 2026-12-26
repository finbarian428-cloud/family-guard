#pragma once

// 学伴守护小终端模块（揉进小智固件版）
//
// 协议与旧 Arduino 固件 v1.2 完全一致：
//   Kterm = HMAC-SHA256(PBKDF2-HMAC-SHA256(主密码,
//           SHA256("familyguard-v1:"+家庭码)[0..16], 60000, 32), "terminal-v1")
//   topic = fg1/<sha256("familyguard-topic:"+家庭码) 前 32 hex>/terminal
//   载荷  = base64(iv12 || AES-256-GCM 密文+tag)
//   LAN   = UDP 39131 收 "FGTERM1|<b64>" 摘要；39132 发 "FGTERMCMD|<b64>" 指令
//   MQTT  = 订阅 topic 收摘要，发布 topic+"/cmd" 发指令
// NVS namespace "xueban"，key 名与旧固件相同（key/topic/broker/lanonly/sound/
// ack_alert/last_alert），旧固件刷过来不用重配家庭码。只存派生钥匙，
// 不存主密码原文、也不存家庭码。
//
// 集成（由集成方改，本模块不碰其他文件）：
//   1. main/CMakeLists.txt 的 SOURCES 加 "xueban/xueban.cc"，
//      PRIV_REQUIRES 加 mqtt（esp-mqtt）；建议同时显式加 lwip nvs_flash json
//      esp_timer（现在靠传递依赖也能过，写明更稳）。
//   2. main.cc：app.Initialize() 之后、app.Run() 之前调 XuebanInit()。
//      必须在 Initialize 之后：那时小智的 LVGL 屏已建好，本模块记下它
//      作为"小智原屏"，平时切到学伴屏，对话时切回去。
//   3. 家庭码配网入口（小智配网页加字段等）拿到家庭码+主密码后调
//      XuebanSetFamilyCode()。PBKDF2 60000 轮要算一会儿，别在 LVGL
//      事件或小智主任务里调，放配网处理任务里调。

// 初始化：读 NVS、建学伴屏、起网络任务和 UI 定时器。重复调用无副作用。
void XuebanInit();

// 设置家庭码+主密码：算 Kterm 和 topic 存 NVS 并立即生效（重连 MQTT、
// 清旧摘要状态）。主密码用完即弃、不落盘。返回是否成功。
// XuebanInit() 之前调用也可以（只存 NVS，Init 时读）。
bool XuebanSetFamilyCode(const char* family_code, const char* main_password);

// 是否已配置家庭码（NVS 里有 key+topic）。配网页面决定要不要提示填时用。
bool XuebanIsConfigured();
