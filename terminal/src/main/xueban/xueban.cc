// 学伴守护模块：见 xueban.h。竖屏 320x480（微雪 ESP32-S3-Touch-LCD-3.5 竖装）。
//
// 线程模型：
//   - 网络任务（本模块自起）：UDP 收摘要、MQTT 收发、解密、解析、发指令。
//     只更新数据结构并置 dirty，绝不碰 LVGL。
//   - LVGL 定时器（250ms，跑在 esp_lvgl_port 的 LVGL 任务里，回调本身
//     已与渲染串行）：轮询 Application 状态切屏、按 dirty/每秒刷新标签、
//     处理报警动作（AbortSpeaking/PlaySound 经 Application::Schedule
//     投递到小智主任务，不在 LVGL 任务里直接动协议状态）。
//   - 初次建屏在 XuebanInit 里用 DisplayLockGuard（小智现有用法）加锁。
//   - 共享数据一把 std::mutex；UI 刷新时在锁内拷快照，锁外写标签。
//
// 字体：开机后从 assets 加载的 common 字库只有 20px 一档（line_height=31），
// 没有小字/大字档，所以版面高度都按 31 一行来排。多行文案用 FitText
// 量宽度裁到指定行数，实在放不下才在 UTF-8 边界截断并加 "..." 明示省略；
// 设备名/应用名等单行字段用 LV_LABEL_LONG_DOT 省略号。
// 布局注意：LVGL 的 lv_obj 容器不设尺寸时默认 130 高（LV_DPI_DEF），在 flex
// 里必须显式给高度或交给 flex_grow，否则会把下面的元素挤出屏幕。

#include "xueban.h"

#include <arpa/inet.h>
#include <cJSON.h>
#include <esp_heap_caps.h>
#include <esp_log.h>
#include <esp_netif.h>
#include <esp_random.h>
#include <esp_timer.h>
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include <lwip/sockets.h>
#include <mqtt_client.h>
#include <nvs.h>
#include <psa/crypto.h>

#include <atomic>
#include <cstdint>
#include <cstring>
#include <ctime>
#include <deque>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "application.h"
#include "assets/lang_config.h"  // Lang::Sounds::OGG_EXCLAMATION / OGG_POPUP
#include "board.h"
#include "device_state.h"
#include "display.h"  // DisplayLockGuard, HAVE_LVGL, lvgl.h
#include "lvgl_font.h"
#include "protocols/protocol.h"  // AbortReason

#define TAG "xueban"

LV_FONT_DECLARE(BUILTIN_TEXT_FONT);

namespace {

// ---------------------------------------------------------------- 配置/状态
constexpr int kUdpSummaryPort = 39131;
constexpr int kUdpCmdPort = 39132;
constexpr size_t kMaxPayload = 8192;  // base64 摘要上限，与 v1.2 一致
constexpr const char* kBrokers[] = {"broker.emqx.io", "test.mosquitto.org"};

struct Device {
    std::string name, label, visible[4];
    bool vis_focused[4] = {};
    int vis_area[4] = {};
    int vis_count = 0;
    int64_t since = 0, last_seen = 0;
    int battery = -1;
    bool screen = false, online = false, blacklist_on = true;
    int blacklist_count = 0;
    bool whitelist_on = false, recents = false;
    std::string id, pkg, pomo_phase;
    int64_t pomo_end_at = 0, rest_until = 0;
    int today_sec = 0, blocked_today = 0;
    std::string top_label[3];
    int top_sec[3] = {};
    int top_count = 0;
};

struct AlertRec {
    std::string device, text;
    int64_t ts = 0;
};

struct PendingCmd {
    std::string action;  // "remind" | "close"
    std::string target_id, target_name, text;
};

// 以下全部由 g_mutex 保护（UI 定时器拷快照后使用）。
std::mutex g_mutex;
uint8_t g_comm_key[32] = {};  // Kterm
bool g_have_key = false;
std::string g_topic, g_broker;  // g_broker 空 = 用公共 broker 轮换
bool g_lan_only = false;
bool g_sound_on = true;
int64_t g_ack_alert_ts = 0;   // NVS ack_alert
int64_t g_last_alert_ts = 0;  // NVS last_alert（响铃去重，跨重启）

Device g_devices[4];
int g_device_count = 0;
std::string g_from_name;
int64_t g_last_summary_ts = 0;   // 摘要里的 ts（手机时钟）
int64_t g_summary_at_ms = 0;     // 收到摘要时的本机单调毫秒
bool g_summary_fresh = false;    // 首份可能是旧 retained，先标"上次状态"
std::string g_alert_text, g_alert_device, g_alert_kind;
int64_t g_alert_ts = 0;
bool g_alert_acked = true;
AlertRec g_alert_hist[8];
int g_alert_hist_count = 0;
std::deque<PendingCmd> g_cmd_queue;
std::string g_mqtt_pending;  // MQTT 任务投递、网络任务消费的待解密载荷
bool g_mqtt_restart = false; // 配置变更后让网络任务重建 MQTT 客户端
std::string g_mqtt_status = "未连";

std::atomic<bool> g_dirty{true};
std::atomic<bool> g_inited{false};

// 报警动作投递（网络任务写、UI 定时器消费）：1=软提示音 2=硬报警
std::atomic<int> g_pending_alert_action{0};

int64_t NowMonoMs() { return esp_timer_get_time() / 1000; }

// 估算"现在"的墙钟毫秒：以最近摘要 ts 为锚 + 本机流逝时间（同 v1.2）；
// 系统时间已同步（小智 SNTP）且更大时用系统时间。
int64_t NowWallMsLocked() {
    int64_t est = 0;
    if (g_last_summary_ts > 0) est = g_last_summary_ts + (NowMonoMs() - g_summary_at_ms);
    int64_t sys = (int64_t)time(nullptr) * 1000;
    if (sys > 1700000000000LL && sys > est) est = sys;
    return est;
}

// ---------------------------------------------------------------- NVS
// 与旧 Arduino 固件同 namespace 同 key 名同类型：
// Preferences putBytes=blob, putString=str, putBool=u8, putLong64=i64。
bool NvsLoad() {
    nvs_handle_t h;
    if (nvs_open("xueban", NVS_READONLY, &h) != ESP_OK) return false;
    size_t len = sizeof(g_comm_key);
    bool have_key = nvs_get_blob(h, "key", g_comm_key, &len) == ESP_OK && len == 32;
    char buf[160];
    size_t blen = sizeof(buf);
    if (nvs_get_str(h, "topic", buf, &blen) == ESP_OK) g_topic = buf;
    blen = sizeof(buf);
    if (nvs_get_str(h, "broker", buf, &blen) == ESP_OK) g_broker = buf;
    uint8_t u8 = 0;
    if (nvs_get_u8(h, "lanonly", &u8) == ESP_OK) g_lan_only = u8 != 0;
    u8 = 1;
    if (nvs_get_u8(h, "sound", &u8) == ESP_OK) g_sound_on = u8 != 0;
    nvs_get_i64(h, "ack_alert", &g_ack_alert_ts);
    nvs_get_i64(h, "last_alert", &g_last_alert_ts);
    nvs_close(h);
    g_have_key = have_key && !g_topic.empty();
    return g_have_key;
}

void NvsSaveKeyTopic(const uint8_t key[32], const std::string& topic) {
    nvs_handle_t h;
    if (nvs_open("xueban", NVS_READWRITE, &h) != ESP_OK) return;
    nvs_set_blob(h, "key", key, 32);
    nvs_set_str(h, "topic", topic.c_str());
    nvs_commit(h);
    nvs_close(h);
}

void NvsSaveU8(const char* name, uint8_t v) {
    nvs_handle_t h;
    if (nvs_open("xueban", NVS_READWRITE, &h) != ESP_OK) return;
    nvs_set_u8(h, name, v);
    nvs_commit(h);
    nvs_close(h);
}

void NvsSaveI64(const char* name, int64_t v) {
    nvs_handle_t h;
    if (nvs_open("xueban", NVS_READWRITE, &h) != ESP_OK) return;
    nvs_set_i64(h, name, v);
    nvs_commit(h);
    nvs_close(h);
}

// ---------------------------------------------------------------- 加密
// 与 App / v1.2 同一派生，逐行对应旧固件 deriveKey()。
bool Sha256(const uint8_t* data, size_t len, uint8_t out[32]) {
    size_t olen = 0;
    return psa_hash_compute(PSA_ALG_SHA_256, data, len, out, 32, &olen) == PSA_SUCCESS &&
           olen == 32;
}

bool DeriveKey(const std::string& family_code, const std::string& password, uint8_t key[32],
               std::string& topic) {
    if (psa_crypto_init() != PSA_SUCCESS) return false;
    std::string salt_src = "familyguard-v1:" + family_code;
    uint8_t salt_full[32];
    if (!Sha256((const uint8_t*)salt_src.data(), salt_src.size(), salt_full)) return false;
    uint8_t comm[32];
    psa_key_derivation_operation_t op = PSA_KEY_DERIVATION_OPERATION_INIT;
    psa_status_t st = psa_key_derivation_setup(&op, PSA_ALG_PBKDF2_HMAC(PSA_ALG_SHA_256));
    if (st == PSA_SUCCESS)
        st = psa_key_derivation_input_integer(&op, PSA_KEY_DERIVATION_INPUT_COST, 60000);
    if (st == PSA_SUCCESS)
        st = psa_key_derivation_input_bytes(&op, PSA_KEY_DERIVATION_INPUT_SALT, salt_full, 16);
    if (st == PSA_SUCCESS)
        st = psa_key_derivation_input_bytes(&op, PSA_KEY_DERIVATION_INPUT_PASSWORD,
                                            (const uint8_t*)password.data(), password.size());
    if (st == PSA_SUCCESS) st = psa_key_derivation_output_bytes(&op, comm, 32);
    psa_key_derivation_abort(&op);
    if (st != PSA_SUCCESS) return false;
    // Kterm = HMAC-SHA256(comm, "terminal-v1")，域分离：终端拿不到通信钥匙本体
    psa_key_attributes_t attr = PSA_KEY_ATTRIBUTES_INIT;
    psa_set_key_type(&attr, PSA_KEY_TYPE_HMAC);
    psa_set_key_usage_flags(&attr, PSA_KEY_USAGE_SIGN_MESSAGE);
    psa_set_key_algorithm(&attr, PSA_ALG_HMAC(PSA_ALG_SHA_256));
    psa_key_id_t kid = 0;
    st = psa_import_key(&attr, comm, 32, &kid);
    size_t olen = 0;
    if (st == PSA_SUCCESS)
        st = psa_mac_compute(kid, PSA_ALG_HMAC(PSA_ALG_SHA_256),
                             (const uint8_t*)"terminal-v1", 11, key, 32, &olen);
    if (kid) psa_destroy_key(kid);
    memset(comm, 0, sizeof(comm));
    if (st != PSA_SUCCESS || olen != 32) return false;
    std::string topic_src = "familyguard-topic:" + family_code;
    uint8_t th[32];
    if (!Sha256((const uint8_t*)topic_src.data(), topic_src.size(), th)) return false;
    char hex[33];
    for (int i = 0; i < 16; i++) snprintf(hex + i * 2, 3, "%02x", th[i]);
    topic = std::string("fg1/") + hex + "/terminal";
    return true;
}

int B64Decode(const std::string& in, uint8_t* out, size_t cap) {
    static const char* kTable =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    int val = 0, valb = -8;
    size_t n = 0;
    for (char c : in) {
        const char* p = strchr(kTable, c);
        if (!p) continue;
        val = (val << 6) | (int)(p - kTable);
        valb += 6;
        if (valb >= 0) {
            if (n >= cap) return -1;
            out[n++] = (uint8_t)((val >> valb) & 0xFF);
            valb -= 8;
        }
    }
    return (int)n;
}

std::string B64Encode(const uint8_t* in, size_t len) {
    static const char* kTable =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::string out;
    out.reserve((len + 2) / 3 * 4);
    for (size_t i = 0; i < len; i += 3) {
        size_t n = len - i < 3 ? len - i : 3;
        uint32_t v = (uint32_t)in[i] << 16;
        if (n > 1) v |= (uint32_t)in[i + 1] << 8;
        if (n > 2) v |= in[i + 2];
        out += kTable[(v >> 18) & 63];
        out += kTable[(v >> 12) & 63];
        out += n > 1 ? kTable[(v >> 6) & 63] : '=';
        out += n > 2 ? kTable[v & 63] : '=';
    }
    return out;
}

// 大缓冲放 PSRAM（这块板有），没有就退回内部 RAM；只在网络任务里用。
uint8_t* g_raw_buf = nullptr;    // base64 解码后 / 待加密组装
uint8_t* g_plain_buf = nullptr;  // 解密明文
void AllocCryptoBuffers() {
    if (g_raw_buf) return;
    g_raw_buf = (uint8_t*)heap_caps_malloc(kMaxPayload, MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
    g_plain_buf = (uint8_t*)heap_caps_malloc(kMaxPayload, MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
    if (!g_raw_buf) g_raw_buf = (uint8_t*)malloc(kMaxPayload);
    if (!g_plain_buf) g_plain_buf = (uint8_t*)malloc(kMaxPayload);
}

bool DecryptPayload(const std::string& b64, std::string& plain) {
    uint8_t key[32];
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!g_have_key) return false;
        memcpy(key, g_comm_key, 32);
    }
    if (psa_crypto_init() != PSA_SUCCESS) return false;
    int raw_len = B64Decode(b64, g_raw_buf, kMaxPayload);
    if (raw_len <= 12 + 16) return false;
    psa_key_attributes_t attr = PSA_KEY_ATTRIBUTES_INIT;
    psa_set_key_type(&attr, PSA_KEY_TYPE_AES);
    psa_set_key_usage_flags(&attr, PSA_KEY_USAGE_DECRYPT);
    psa_set_key_algorithm(&attr, PSA_ALG_GCM);
    psa_key_id_t kid = 0;
    if (psa_import_key(&attr, key, 32, &kid) != PSA_SUCCESS) return false;
    size_t olen = 0;
    psa_status_t st = psa_aead_decrypt(kid, PSA_ALG_GCM, g_raw_buf, 12, nullptr, 0,
                                       g_raw_buf + 12, raw_len - 12, g_plain_buf,
                                       kMaxPayload - 1, &olen);
    psa_destroy_key(kid);
    memset(key, 0, sizeof(key));
    if (st != PSA_SUCCESS) return false;
    plain.assign((const char*)g_plain_buf, olen);
    return true;
}

bool EncryptPayload(const std::string& plain, std::string& out_b64) {
    uint8_t key[32];
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!g_have_key) return false;
        memcpy(key, g_comm_key, 32);
    }
    if (psa_crypto_init() != PSA_SUCCESS) return false;
    uint8_t iv[12];
    esp_fill_random(iv, sizeof(iv));
    psa_key_attributes_t attr = PSA_KEY_ATTRIBUTES_INIT;
    psa_set_key_type(&attr, PSA_KEY_TYPE_AES);
    psa_set_key_usage_flags(&attr, PSA_KEY_USAGE_ENCRYPT);
    psa_set_key_algorithm(&attr, PSA_ALG_GCM);
    psa_key_id_t kid = 0;
    if (psa_import_key(&attr, key, 32, &kid) != PSA_SUCCESS) return false;
    size_t olen = 0;
    // 密文直接写进 g_raw_buf 的 iv 之后，省一次拷贝
    psa_status_t st = psa_aead_encrypt(kid, PSA_ALG_GCM, iv, 12, nullptr, 0,
                                       (const uint8_t*)plain.data(), plain.size(),
                                       g_raw_buf + 12, kMaxPayload - 12, &olen);
    psa_destroy_key(kid);
    memset(key, 0, sizeof(key));
    if (st != PSA_SUCCESS) return false;
    memcpy(g_raw_buf, iv, 12);
    out_b64 = B64Encode(g_raw_buf, 12 + olen);
    return true;
}

// ---------------------------------------------------------------- 摘要解析
// 字段与默认值逐项对应 v1.2 handleSummaryJson()。
std::string JsonStr(const cJSON* obj, const char* name, const char* dflt = "") {
    const cJSON* v = cJSON_GetObjectItemCaseSensitive(obj, name);
    return cJSON_IsString(v) && v->valuestring ? v->valuestring : dflt;
}
int64_t JsonI64(const cJSON* obj, const char* name, int64_t dflt = 0) {
    const cJSON* v = cJSON_GetObjectItemCaseSensitive(obj, name);
    return cJSON_IsNumber(v) ? (int64_t)v->valuedouble : dflt;
}
int JsonInt(const cJSON* obj, const char* name, int dflt = 0) {
    return (int)JsonI64(obj, name, dflt);
}
bool JsonBool(const cJSON* obj, const char* name, bool dflt) {
    const cJSON* v = cJSON_GetObjectItemCaseSensitive(obj, name);
    return cJSON_IsBool(v) ? cJSON_IsTrue(v) : dflt;
}

// 只在网络任务里调用。
void HandleSummaryJson(const std::string& json, const char* src = "?") {
    cJSON* doc = cJSON_Parse(json.c_str());
    if (!doc) return;
    if (JsonStr(doc, "type") != "terminal_summary" || JsonInt(doc, "v", 1) != 1) {
        cJSON_Delete(doc);
        return;
    }
    int64_t ts = JsonI64(doc, "ts");
    std::lock_guard<std::mutex> lock(g_mutex);
    if (ts <= g_last_summary_ts) {  // 过期/重放/旧 retained
        cJSON_Delete(doc);
        return;
    }
    g_summary_fresh = g_last_summary_ts > 0;  // 首份可能是旧 retained
    g_from_name = JsonStr(doc, "fromName");
    g_last_summary_ts = ts;
    g_device_count = 0;
    const cJSON* devs = cJSON_GetObjectItemCaseSensitive(doc, "devices");
    const cJSON* d = nullptr;
    cJSON_ArrayForEach(d, devs) {
        if (g_device_count >= 4) break;
        Device& dev = g_devices[g_device_count++];
        dev = Device{};
        dev.name = JsonStr(d, "name", "设备");
        dev.label = JsonStr(d, "label");
        dev.since = JsonI64(d, "since");
        dev.last_seen = JsonI64(d, "lastSeen");
        dev.battery = JsonInt(d, "battery", -1);
        dev.screen = JsonBool(d, "screen", false);
        dev.online = JsonBool(d, "online", false);
        dev.blacklist_on = JsonBool(d, "blacklistOn", true);
        dev.blacklist_count = JsonInt(d, "blacklistCount");
        dev.whitelist_on = JsonBool(d, "whitelistOn", false);
        dev.recents = JsonBool(d, "recents", false);
        dev.id = JsonStr(d, "id");
        dev.pkg = JsonStr(d, "pkg");
        dev.today_sec = JsonInt(d, "todaySec");
        dev.blocked_today = JsonInt(d, "blockedToday");
        dev.pomo_phase = JsonStr(d, "pomoPhase");
        dev.pomo_end_at = JsonI64(d, "pomoEndAt");
        dev.rest_until = JsonI64(d, "restUntil");
        const cJSON* t = nullptr;
        cJSON_ArrayForEach(t, cJSON_GetObjectItemCaseSensitive(d, "todayTop")) {
            if (dev.top_count >= 3) break;
            dev.top_label[dev.top_count] = JsonStr(t, "label");
            dev.top_sec[dev.top_count] = JsonInt(t, "sec");
            dev.top_count++;
        }
        const cJSON* v = nullptr;
        cJSON_ArrayForEach(v, cJSON_GetObjectItemCaseSensitive(d, "visible")) {
            if (dev.vis_count >= 4) break;
            std::string lb = JsonStr(v, "label");
            if (!lb.empty()) {
                dev.vis_focused[dev.vis_count] = JsonBool(v, "focused", false);
                dev.vis_area[dev.vis_count] = JsonInt(v, "area");
                dev.visible[dev.vis_count++] = lb;
            }
        }
    }
    g_summary_at_ms = NowMonoMs();

    const cJSON* a = cJSON_GetObjectItemCaseSensitive(doc, "alert");
    if (cJSON_IsObject(a)) {
        int64_t ats = JsonI64(a, "ts");
        if (ats > g_alert_ts && ats != g_ack_alert_ts) {
            g_alert_ts = ats;
            g_alert_kind = JsonStr(a, "kind");
            g_alert_device = JsonStr(a, "deviceName");
            g_alert_text = JsonStr(a, "text");
            g_alert_acked = false;
            for (int i = g_alert_hist_count < 7 ? g_alert_hist_count : 7; i > 0; i--)
                g_alert_hist[i] = g_alert_hist[i - 1];
            g_alert_hist[0] = {g_alert_device, g_alert_text, ats};
            if (g_alert_hist_count < 8) g_alert_hist_count++;
            // 只对新鲜报警响铃（同手机时钟）：迟到的摘要别半夜响。
            // 冷却：同设备+同文案 60s 内只响一次。判定同 v1.2。
            static std::string last_ring_key;
            static int64_t last_ring_ts = 0;
            std::string ring_key = g_alert_device + "|" + g_alert_text;
            bool fresh = g_last_summary_ts - ats < 60000;
            bool cooled = ring_key != last_ring_key || ats - last_ring_ts > 60000;
            if (ats != g_last_alert_ts && fresh && cooled && g_summary_fresh) {
                g_last_alert_ts = ats;
                last_ring_key = ring_key;
                last_ring_ts = ats;
                NvsSaveI64("last_alert", ats);
                bool hard = g_alert_kind == "alert" || g_alert_kind == "rule_alert" ||
                            g_alert_kind == "tamper" || g_alert_kind == "security_alert";
                // 不在这里动音频/屏幕：投递给 UI 定时器统一处理
                g_pending_alert_action.store(hard ? 2 : 1);
            }
        }
    }
    cJSON_Delete(doc);
    // 诊断：摘要从哪路来、隔多久来一份、手机字段带全没有
    {
        static int64_t last_rx_mono = 0;
        static bool first_logged = false;
        int64_t rx_now = NowMonoMs();
        ESP_LOGI(TAG, "summary ok src=%s ts=%lld devs=%d dt=%lldms", src, (long long)ts,
                 g_device_count, (long long)(last_rx_mono ? rx_now - last_rx_mono : 0));
        last_rx_mono = rx_now;
        if (!first_logged) {
            first_logged = true;
        }
    }
    g_dirty.store(true);
}

void HandleEncrypted(const std::string& payload, const char* src) {
    std::string plain;
    if (DecryptPayload(payload, plain)) {
        HandleSummaryJson(plain, src);
        return;
    }
    static int64_t last_warn = 0;
    int64_t now = NowMonoMs();
    if (now - last_warn > 10000) {
        last_warn = now;
        ESP_LOGW(TAG, "decrypt failed src=%s len=%u", src, (unsigned)payload.size());
    }
}

// ---------------------------------------------------------------- 指令发送
// 格式同 v1.2 sendTerminalCmd()：UDP 广播 39132 "FGTERMCMD|<b64>" +
// MQTT 发布 topic+"/cmd"。只在网络任务里调用（UI 只入队）。
esp_mqtt_client_handle_t g_mqtt_client = nullptr;
std::atomic<bool> g_mqtt_connected{false};
std::atomic<int64_t> g_mqtt_rx_at{0};   // 最近一次 MQTT 收到完整载荷的本机毫秒

void SendTerminalCmd(const PendingCmd& cmd) {
    int64_t now_ms;
    std::string topic;
    bool lan_only;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        now_ms = NowWallMsLocked();
        topic = g_topic;
        lan_only = g_lan_only;
    }
    cJSON* doc = cJSON_CreateObject();
    cJSON_AddStringToObject(doc, "type", "terminal_cmd");
    cJSON_AddStringToObject(doc, "action", cmd.action.c_str());
    cJSON_AddStringToObject(doc, "targetId", cmd.target_id.c_str());
    cJSON_AddStringToObject(doc, "targetName", cmd.target_name.c_str());
    cJSON_AddStringToObject(doc, "text", cmd.text.c_str());
    cJSON_AddNumberToObject(doc, "ts", (double)now_ms);
    char nonce[40];
    snprintf(nonce, sizeof(nonce), "%lx%lld", (unsigned long)esp_random(),
             (long long)NowMonoMs());
    cJSON_AddStringToObject(doc, "nonce", nonce);
    char* json = cJSON_PrintUnformatted(doc);
    cJSON_Delete(doc);
    if (!json) return;
    std::string enc;
    bool ok = EncryptPayload(json, enc);
    cJSON_free(json);
    if (!ok) return;

    // LAN 广播一份
    int udp_ret = -999;
    int sock = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    if (sock >= 0) {
        int on = 1;
        setsockopt(sock, SOL_SOCKET, SO_BROADCAST, &on, sizeof(on));
        sockaddr_in addr = {};
        addr.sin_family = AF_INET;
        addr.sin_port = htons(kUdpCmdPort);
        addr.sin_addr.s_addr = inet_addr("255.255.255.255");
        std::string pkt = "FGTERMCMD|" + enc;
        udp_ret = (int)sendto(sock, pkt.data(), pkt.size(), 0, (sockaddr*)&addr, sizeof(addr));
        close(sock);
    }
    // MQTT 一份
    int mqtt_mid = -1;
    std::string cmd_topic = topic + "/cmd";
    if (!lan_only && g_mqtt_client && g_mqtt_connected.load()) {
        mqtt_mid = esp_mqtt_client_publish(g_mqtt_client, cmd_topic.c_str(), enc.c_str(),
                                           (int)enc.size(), 0, 0);
    }
    ESP_LOGI(TAG, "cmd %s -> %s id='%s' ts=%lld udp=%d mqtt_mid=%d lan_only=%d topic=%s len=%u",
             cmd.action.c_str(), cmd.target_name.c_str(), cmd.target_id.c_str(),
             (long long)now_ms, udp_ret, mqtt_mid, (int)lan_only, cmd_topic.c_str(),
             (unsigned)enc.size());
}

// ---------------------------------------------------------------- MQTT
// 逻辑同 v1.2 mqttLoop()：自定义 broker 优先；否则 broker.emqx.io 主、
// test.mosquitto.org 备——连不上换下一个；连上了但 90s 没摘要（多半和
// 手机不在同一个 broker 上）就断开回到主 broker 重连。
int g_broker_idx = 0;
std::atomic<bool> g_mqtt_ever_connected{false};   // 当前客户端连上过没有
std::atomic<int64_t> g_mqtt_connected_at{0};
int64_t g_mqtt_last_try = 0;
std::string g_mqtt_rx;                // 分片累积（MQTT 任务里写）

void MqttEventHandler(void*, esp_event_base_t, int32_t event_id, void* event_data) {
    auto* event = (esp_mqtt_event_handle_t)event_data;
    switch ((esp_mqtt_event_id_t)event_id) {
        case MQTT_EVENT_CONNECTED: {
            g_mqtt_connected.store(true);
            std::string topic;
            {
                std::lock_guard<std::mutex> lock(g_mutex);
                topic = g_topic;
                g_mqtt_status = "已连";
            }
            g_mqtt_ever_connected = true;
            g_mqtt_connected_at = NowMonoMs();
            if (g_mqtt_client && !topic.empty())
                esp_mqtt_client_subscribe(g_mqtt_client, topic.c_str(), 0);
            ESP_LOGI(TAG, "mqtt connected, subscribed %s", topic.c_str());
            break;
        }
        case MQTT_EVENT_DISCONNECTED:
            g_mqtt_connected.store(false);
            {
                std::lock_guard<std::mutex> lock(g_mutex);
                g_mqtt_status = "未连";
            }
            break;
        case MQTT_EVENT_DATA: {
            // 载荷可能分片到达，攒齐再投递给网络任务解密
            if (event->current_data_offset == 0) g_mqtt_rx.clear();
            if (g_mqtt_rx.size() + event->data_len <= kMaxPayload)
                g_mqtt_rx.append(event->data, event->data_len);
            if (event->current_data_offset + event->data_len >= event->total_data_len) {
                {
                    std::lock_guard<std::mutex> lock(g_mutex);
                    g_mqtt_pending = g_mqtt_rx;  // 摘要互相覆盖，留最新一份即可
                    g_mqtt_rx.clear();
                }
                g_mqtt_rx_at.store(NowMonoMs());
            }
            break;
        }
        default:
            break;
    }
}

std::string BrokerUriLocked() {
    if (!g_broker.empty()) {
        if (g_broker.find("://") != std::string::npos) return g_broker;
        if (g_broker.find(':') != std::string::npos) return "mqtt://" + g_broker;
        return "mqtt://" + g_broker + ":1883";
    }
    return std::string("mqtt://") + kBrokers[g_broker_idx] + ":1883";
}

void MqttStopClient() {
    if (!g_mqtt_client) return;
    esp_mqtt_client_stop(g_mqtt_client);
    esp_mqtt_client_destroy(g_mqtt_client);
    g_mqtt_client = nullptr;
    g_mqtt_connected.store(false);
    g_mqtt_ever_connected = false;
}

// 网络任务里周期调用：按 v1.2 逻辑维护 MQTT 客户端。
void MqttMaintain(bool wifi_up) {
    bool have_key, lan_only, restart;
    std::string uri;
    int64_t summary_at;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        have_key = g_have_key;
        lan_only = g_lan_only;
        restart = g_mqtt_restart;
        g_mqtt_restart = false;
        uri = BrokerUriLocked();
        summary_at = g_summary_at_ms;
        if (lan_only) g_mqtt_status = "仅局域网";
        else if (!have_key) g_mqtt_status = "未配家庭码";
    }
    if (!wifi_up || !have_key || lan_only) {
        if (g_mqtt_client) MqttStopClient();
        return;
    }
    int64_t now = NowMonoMs();
    if (restart && g_mqtt_client) {
        MqttStopClient();
        g_broker_idx = 0;
        g_mqtt_last_try = 0;
    }
    if (g_mqtt_client) {
        bool summary_stale = summary_at == 0 || now - summary_at > 60000;
        int64_t rx_at = g_mqtt_rx_at.load();
        bool mqtt_idle = rx_at == 0 || now - rx_at > 30000;
        if (g_mqtt_connected.load()) {
            // 只有连在备用 broker 上才需要主动切回主 broker：主 broker 本身由
            // esp-mqtt 自动重连/重订阅，手机关着 App 不推数据时反复断开重连纯属添乱。
            if (g_broker_idx != 0 && mqtt_idle && summary_stale &&
                now - g_mqtt_connected_at > 20000) {
                ESP_LOGW(TAG, "no summary 20s on backup broker, back to primary");
                MqttStopClient();
                g_broker_idx = 0;
                g_mqtt_last_try = 0;
            } else if (g_broker_idx != 0 && mqtt_idle && !summary_stale) {
                // LAN UDP 有摘要但备用 broker 一路没数据：手机不在备用 broker 上
                ESP_LOGW(TAG, "mqtt silent while udp ok, back to primary broker");
                MqttStopClient();
                g_broker_idx = 0;
                g_mqtt_last_try = 0;
            }
        } else if (!g_mqtt_ever_connected && now - g_mqtt_last_try > 8000) {
            // 这个 broker 根本连不上，换备用的（自定义 broker 不轮换）
            bool custom;
            {
                std::lock_guard<std::mutex> lock(g_mutex);
                custom = !g_broker.empty();
            }
            MqttStopClient();
            if (!custom) g_broker_idx = (g_broker_idx + 1) % 2;
            g_mqtt_last_try = 0;
        }
        return;
    }
    if (now - g_mqtt_last_try < 5000) return;
    g_mqtt_last_try = now;
    char cid[32];
    snprintf(cid, sizeof(cid), "fgterm-%lx", (unsigned long)esp_random());
    esp_mqtt_client_config_t cfg = {};
    cfg.broker.address.uri = uri.c_str();
    cfg.credentials.client_id = cid;
    cfg.session.keepalive = 60;
    cfg.buffer.size = (int)kMaxPayload;   // 摘要 base64 最长约 8K
    cfg.buffer.out_size = 2048;
    cfg.task.stack_size = 6144;
    g_mqtt_client = esp_mqtt_client_init(&cfg);
    if (!g_mqtt_client) return;
    esp_mqtt_client_register_event(g_mqtt_client, (esp_mqtt_event_id_t)ESP_EVENT_ANY_ID,
                                   MqttEventHandler, nullptr);
    if (esp_mqtt_client_start(g_mqtt_client) != ESP_OK) {
        MqttStopClient();
        return;
    }
    ESP_LOGI(TAG, "mqtt connecting %s", uri.c_str());
}

bool WifiUp(std::string* ip_out = nullptr) {
    esp_netif_t* netif = esp_netif_get_handle_from_ifkey("WIFI_STA_DEF");
    if (!netif) return false;
    esp_netif_ip_info_t info = {};
    if (esp_netif_get_ip_info(netif, &info) != ESP_OK || info.ip.addr == 0) return false;
    if (ip_out) {
        char buf[16];
        esp_ip4addr_ntoa(&info.ip, buf, sizeof(buf));
        *ip_out = buf;
    }
    return true;
}

// ---------------------------------------------------------------- 网络任务
void NetTask(void*) {
    AllocCryptoBuffers();
    int udp_sock = -1;
    std::vector<char> rx(kMaxPayload);
    int64_t udp_window_start = 0;
    int udp_count = 0;
    while (true) {
        bool wifi_up = WifiUp();
        if (wifi_up && udp_sock < 0) {
            udp_sock = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
            if (udp_sock >= 0) {
                int on = 1;
                setsockopt(udp_sock, SOL_SOCKET, SO_BROADCAST, &on, sizeof(on));
                sockaddr_in addr = {};
                addr.sin_family = AF_INET;
                addr.sin_port = htons(kUdpSummaryPort);
                addr.sin_addr.s_addr = htonl(INADDR_ANY);
                if (bind(udp_sock, (sockaddr*)&addr, sizeof(addr)) != 0) {
                    close(udp_sock);
                    udp_sock = -1;
                }
            }
        }
        if (!wifi_up && udp_sock >= 0) {
            close(udp_sock);
            udp_sock = -1;
        }

        if (udp_sock >= 0) {
            fd_set rfds;
            FD_ZERO(&rfds);
            FD_SET(udp_sock, &rfds);
            timeval tv = {0, 200000};  // 200ms 醒一次处理队列/MQTT 维护
            if (select(udp_sock + 1, &rfds, nullptr, nullptr, &tv) > 0) {
                int n = recvfrom(udp_sock, rx.data(), rx.size() - 1, 0, nullptr, nullptr);
                int64_t now = NowMonoMs();
                if (now - udp_window_start > 1000) {
                    udp_window_start = now;
                    udp_count = 0;
                }
                // 限速 10 包/秒，同 v1.2，防局域网洪泛把任务占满
                if (n > 8 && n < 6000 && ++udp_count <= 10) {
                    rx[n] = 0;
                    if (strncmp(rx.data(), "FGTERM1|", 8) == 0)
                        HandleEncrypted(std::string(rx.data() + 8, n - 8), "udp");
                }
            }
        } else {
            vTaskDelay(pdMS_TO_TICKS(200));
        }

        // MQTT 投递的摘要
        std::string pending;
        {
            std::lock_guard<std::mutex> lock(g_mutex);
            pending.swap(g_mqtt_pending);
        }
        if (!pending.empty()) HandleEncrypted(pending, "mqtt");

        // UI 入队的指令
        while (true) {
            PendingCmd cmd;
            {
                std::lock_guard<std::mutex> lock(g_mutex);
                if (g_cmd_queue.empty()) break;
                cmd = g_cmd_queue.front();
                g_cmd_queue.pop_front();
            }
            SendTerminalCmd(cmd);
        }

        MqttMaintain(wifi_up);
    }
}

// ---------------------------------------------------------------- UI
// 竖屏 320x480：顶栏 44 + 报警横幅（有才占高）+ 内容 + 底栏 52（仅主页）。
// 主页两张设备卡上下堆叠（竖屏宽度放不下并排）；点卡进详情；
// 报警记录/设置是同屏子页。
//
// 布局常量集中在这里，改方向/改尺寸只动这一处。
// 原横屏 480x320 版本里这些宽度是散落硬编码的（196/360/432/448 等），
// 竖屏下 432/448 直接超出屏宽 320，是正文被截断的直接原因。
namespace layout {
constexpr int kScreenW = 320;
constexpr int kScreenH = 480;
// 页面内容区左右内边距（content 容器 pad = 8）
constexpr int kPad = 8;
// 页面可用宽度
constexpr int kPageW = kScreenW - kPad * 2;  // 304
// 卡片：竖屏单列堆叠，每张占满页宽
constexpr int kCardW = kPageW;               // 304
constexpr int kCardAccentW = 6;              // 左侧状态色条
constexpr int kCardPad = 4;                  // 卡内四边内边距（竖屏压紧）
// 卡内文字列可用宽度 = 卡宽 - 色条 - 左右内边距
constexpr int kCardTextW = kCardW - kCardAccentW - kCardPad * 2;  // 290
// 报警横幅：横幅 pad 8，右侧「知道了」按钮 92 + 间距 8
constexpr int kBannerTextW = kScreenW - 16 - 92 - 8;  // 204
// 等待/提示整段文字可用宽度
constexpr int kNoteTextW = kPageW - 16;  // 288
// 详情页：竖屏单列，整页可用宽
constexpr int kDetailTextW = kCardTextW;  // 288
// 报警记录列表文字宽
constexpr int kHistTextW = kCardTextW;  // 288
}  // namespace layout

constexpr uint32_t kColBg = 0x10161F, kColCard = 0x212A36, kColText = 0xFFFFFF,
                   kColSub = 0xA8B3C0, kColGreen = 0x35C759, kColRed = 0xE5484D,
                   kColAmber = 0xF5A623, kColBlue = 0x3D9BE9, kColChip = 0x2A3646,
                   kColBanner = 0x641E24;

enum class Page { kHome, kDetail, kHistory, kSettings };
Page g_page = Page::kHome;
int g_detail_idx = -1;
int g_confirm_action = 0;  // 0 无 1 提醒待确认 2 关闭待确认
int64_t g_confirm_until = 0;
int64_t g_toast_until = 0;

lv_obj_t* g_xiaozhi_screen = nullptr;
lv_obj_t* g_xueban_screen = nullptr;
lv_obj_t* g_clock_label = nullptr;
lv_obj_t* g_status_dot = nullptr;
lv_obj_t* g_status_label = nullptr;
lv_obj_t* g_banner = nullptr;
lv_obj_t* g_banner_title = nullptr;
lv_obj_t* g_banner_text = nullptr;
lv_obj_t* g_footer = nullptr;
lv_obj_t* g_toast = nullptr;
lv_obj_t* g_xz_exit_btn = nullptr;   // 小智界面上的「退出」按钮
std::atomic<bool> g_xz_exit_req{false};  // 用户要求退出小智对话
lv_obj_t* g_home_page = nullptr;
lv_obj_t* g_cards_row = nullptr;
lv_obj_t* g_waiting = nullptr;
lv_obj_t* g_waiting_title = nullptr;
lv_obj_t* g_waiting_text = nullptr;
lv_obj_t* g_more_note = nullptr;
lv_obj_t* g_detail_page = nullptr;
lv_obj_t* g_history_page = nullptr;
lv_obj_t* g_settings_page = nullptr;
lv_obj_t* g_sound_switch = nullptr;
lv_obj_t* g_set_family_label = nullptr;
lv_obj_t* g_set_server_label = nullptr;
lv_obj_t* g_set_net_label = nullptr;
lv_obj_t* g_remind_btn = nullptr;
lv_obj_t* g_close_btn = nullptr;

struct CardUi {
    lv_obj_t *root, *accent, *dot, *name, *battery, *app, *meta1, *meta2, *others;
};
CardUi g_cards[2] = {};
struct DetailUi {
    lv_obj_t *name, *status, *app, *dur, *visible, *today, *mode;
    lv_obj_t *top_name[3], *top_mins[3], *top_fill[3], *top_row[3];
};
DetailUi g_detail = {};
lv_obj_t* g_hist_head[8] = {};
lv_obj_t* g_hist_text[8] = {};
lv_obj_t* g_hist_row[8] = {};
lv_obj_t* g_hist_empty = nullptr;

// 字体：优先用当前主题的文字字体——开机后 assets 分区会加载 common 字库
// （6845 字，含学伴页要用到的「语助报记置学伴守护…」）。之前写死
// &BUILTIN_TEXT_FONT 只有 926 字的 basic 子集，缺的字直接不显示，
// 才会出现「语音助手」变成「音手」这种现象。主题还没就绪时才退回内置字库。
const lv_font_t* Font() {
    auto* display = Board::GetInstance().GetDisplay();
    if (display != nullptr) {
        Theme* theme = display->GetTheme();
        if (theme != nullptr) {
            auto f = theme->GetTextFont();
            if (f && f->font() != nullptr) return f->font();
        }
    }
    return &BUILTIN_TEXT_FONT;
}

lv_obj_t* MakeLabel(lv_obj_t* parent, uint32_t color = kColText) {
    lv_obj_t* lb = lv_label_create(parent);
    lv_obj_set_style_text_font(lb, Font(), 0);
    lv_obj_set_style_text_color(lb, lv_color_hex(color), 0);
    lv_label_set_text(lb, "");
    return lb;
}

void NoScroll(lv_obj_t* obj) {
    lv_obj_remove_flag(obj, LV_OBJ_FLAG_SCROLLABLE);
    lv_obj_set_scrollbar_mode(obj, LV_SCROLLBAR_MODE_OFF);
}

lv_obj_t* MakeBox(lv_obj_t* parent, lv_flex_flow_t flow, int pad = 0, int gap = 0) {
    lv_obj_t* box = lv_obj_create(parent);
    lv_obj_set_style_bg_opa(box, LV_OPA_TRANSP, 0);
    lv_obj_set_style_border_width(box, 0, 0);
    lv_obj_set_style_pad_all(box, pad, 0);
    lv_obj_set_style_pad_row(box, gap, 0);
    lv_obj_set_style_pad_column(box, gap, 0);
    lv_obj_set_flex_flow(box, flow);
    NoScroll(box);
    return box;
}

lv_obj_t* MakeButton(lv_obj_t* parent, const char* text, uint32_t bg) {
    lv_obj_t* btn = lv_button_create(parent);
    lv_obj_set_style_bg_color(btn, lv_color_hex(bg), 0);
    lv_obj_set_style_bg_color(btn, lv_color_hex(bg), LV_STATE_PRESSED);
    lv_obj_set_style_radius(btn, 12, 0);
    lv_obj_set_style_pad_all(btn, 6, 0);
    lv_obj_set_flex_flow(btn, LV_FLEX_FLOW_ROW);
    lv_obj_set_flex_align(btn, LV_FLEX_ALIGN_CENTER, LV_FLEX_ALIGN_CENTER,
                          LV_FLEX_ALIGN_CENTER);
    NoScroll(btn);
    lv_obj_t* lb = MakeLabel(btn);
    lv_obj_add_flag(lb, LV_OBJ_FLAG_EVENT_BUBBLE);
    lv_label_set_text(lb, text);
    lv_label_set_long_mode(lb, LV_LABEL_LONG_DOT);
    return btn;
}

lv_obj_t* ButtonLabel(lv_obj_t* btn) { return lv_obj_get_child(btn, 0); }

// 文本在 max_w 宽、max_lines 行内放得下就原样返回；放不下在 UTF-8
// 边界上截断并加 "..." 明示省略（不静默截断）。
std::string FitText(const std::string& text, int max_w, int max_lines) {
    auto fits = [&](const std::string& s) {
        lv_point_t size;
        lv_text_get_size(&size, s.c_str(), Font(), 0, 0, max_w, LV_TEXT_FLAG_NONE);
        return size.y <= max_lines * Font()->line_height;
    };
    if (fits(text)) return text;
    size_t lo = 0, hi = text.size();
    while (lo < hi) {
        size_t mid = (lo + hi + 1) / 2;
        while (mid > 0 && mid < text.size() && (text[mid] & 0xC0) == 0x80) mid--;
        if (mid == 0) break;
        if (fits(text.substr(0, mid) + "..."))
            lo = mid;
        else
            hi = mid - 1;
    }
    while (lo > 0 && lo < text.size() && (text[lo] & 0xC0) == 0x80) lo--;
    return text.substr(0, lo) + "...";
}

std::string FmtDuration(int64_t since_ms, int64_t now_ms) {
    if (since_ms <= 0) return "";
    int64_t sec = (now_ms - since_ms) / 1000;
    if (sec < 0) sec = 0;
    if (sec < 60) return "不到1分钟";
    if (sec < 3600) return std::to_string(sec / 60) + "分钟";
    return std::to_string(sec / 3600) + "小时" + std::to_string((sec % 3600) / 60) + "分";
}

std::string ClockText(int64_t now_ms) {
    if (now_ms <= 0) return "--:--";
    int64_t sec = now_ms / 1000 + 8 * 3600;  // 北京时间，同 v1.2
    char buf[8];
    snprintf(buf, sizeof(buf), "%02d:%02d", (int)((sec / 3600) % 24), (int)((sec / 60) % 60));
    return buf;
}

std::string ModeText(const Device& d) {
    if (d.whitelist_on) return "白名单模式";
    return d.blacklist_on ? "黑名单拦截中" : "黑名单已关";
}

std::string MainAppText(const Device& d) {
    if (d.recents) return "多任务界面";
    if (!d.screen && d.online) return "息屏休息";
    return d.label.empty() ? "（无上报）" : d.label;
}

void ShowToast(const char* text) {
    lv_label_set_text(g_toast, text);
    lv_obj_align(g_toast, LV_ALIGN_BOTTOM_MID, 0, -64);
    lv_obj_remove_flag(g_toast, LV_OBJ_FLAG_HIDDEN);
    g_toast_until = NowMonoMs() + 2500;
}

void ShowPage() {
    lv_obj_add_flag(g_home_page, LV_OBJ_FLAG_HIDDEN);
    lv_obj_add_flag(g_detail_page, LV_OBJ_FLAG_HIDDEN);
    lv_obj_add_flag(g_history_page, LV_OBJ_FLAG_HIDDEN);
    lv_obj_add_flag(g_settings_page, LV_OBJ_FLAG_HIDDEN);
    lv_obj_t* cur = g_page == Page::kHome      ? g_home_page
                    : g_page == Page::kDetail  ? g_detail_page
                    : g_page == Page::kHistory ? g_history_page
                                               : g_settings_page;
    lv_obj_remove_flag(cur, LV_OBJ_FLAG_HIDDEN);
    if (g_page == Page::kHome)
        lv_obj_remove_flag(g_footer, LV_OBJ_FLAG_HIDDEN);
    else
        lv_obj_add_flag(g_footer, LV_OBJ_FLAG_HIDDEN);
}

// 快照刷新：锁内拷数据，锁外写标签。只在 LVGL 定时器/事件里调用。
void RefreshUi() {
    struct Snap {
        Device devices[4];
        int count;
        bool have_key, lan_only, sound_on, fresh, acked;
        int64_t summary_at, alert_ts, now_wall;
        std::string alert_text, alert_device, mqtt_status;
        AlertRec hist[8];
        int hist_count;
    };
    // 快照有几 KB，放堆上（main 组件有 -Werror=frame-larger-than=1536）
    auto snap = std::make_unique<Snap>();
    Snap& s = *snap;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        for (int i = 0; i < 4; i++) s.devices[i] = g_devices[i];
        s.count = g_device_count;
        s.have_key = g_have_key;
        s.lan_only = g_lan_only;
        s.sound_on = g_sound_on;
        s.fresh = g_summary_fresh;
        s.acked = g_alert_acked;
        s.summary_at = g_summary_at_ms;
        s.alert_ts = g_alert_ts;
        s.alert_text = g_alert_text;
        s.alert_device = g_alert_device;
        s.mqtt_status = g_mqtt_status;
        s.hist_count = g_alert_hist_count;
        for (int i = 0; i < 8; i++) s.hist[i] = g_alert_hist[i];
        s.now_wall = NowWallMsLocked();
    }
    int64_t now = s.now_wall;
    std::string ip;
    bool wifi_up = WifiUp(&ip);

    lv_label_set_text(g_clock_label, ClockText(now).c_str());
    const char* status;
    uint32_t status_color;
    if (!s.have_key) {
        status = "未配家庭码"; status_color = kColAmber;
    } else if (!wifi_up) {
        status = "WiFi未连"; status_color = kColRed;
    } else if (s.summary_at == 0) {
        status = "等数据"; status_color = kColAmber;
    } else if (!s.fresh) {
        status = "上次状态"; status_color = kColAmber;
    } else if (NowMonoMs() - s.summary_at > 60000) {
        status = "数据旧"; status_color = kColAmber;
    } else {
        status = "已连接"; status_color = kColGreen;
    }
    lv_label_set_text(g_status_label, status);
    lv_obj_set_style_text_color(g_status_label, lv_color_hex(status_color), 0);
    lv_obj_set_style_bg_color(g_status_dot, lv_color_hex(status_color), 0);

    // 报警横幅：未确认且 10 分钟内（同 v1.2）
    bool show_banner = !s.acked && !s.alert_text.empty() && now - s.alert_ts < 10 * 60000LL;
    if (show_banner) {
        lv_obj_remove_flag(g_banner, LV_OBJ_FLAG_HIDDEN);
        lv_label_set_text(g_banner_title, ("! " + s.alert_device).c_str());
        lv_label_set_text(g_banner_text, FitText(s.alert_text, layout::kBannerTextW, 2).c_str());
    } else {
        lv_obj_add_flag(g_banner, LV_OBJ_FLAG_HIDDEN);
    }

    // 主页：无数据时显示等待/未配提示，否则两张卡
    if (s.count == 0) {
        lv_obj_add_flag(g_cards_row, LV_OBJ_FLAG_HIDDEN);
        lv_obj_remove_flag(g_waiting, LV_OBJ_FLAG_HIDDEN);
        if (!s.have_key) {
            lv_label_set_text(g_waiting_title, "还没填家庭码");
            lv_label_set_text(g_waiting_text,
                              "在小智配网页里填学伴守护的家庭码和主密码，填好就能在这里"
                              "看到设备状态。主密码只用来算加密钥匙，不会保存原文。");
        } else {
            lv_label_set_text(g_waiting_title, "等待监控端数据...");
            lv_label_set_text(g_waiting_text,
                              "确认手机已打开学伴守护的“小终端显示”；"
                              "也可能是家庭码/主密码填错。");
        }
    } else {
        lv_obj_remove_flag(g_cards_row, LV_OBJ_FLAG_HIDDEN);
        lv_obj_add_flag(g_waiting, LV_OBJ_FLAG_HIDDEN);
    }
    lv_obj_add_flag(g_more_note, LV_OBJ_FLAG_HIDDEN);
    if (s.count > 2) {
        lv_obj_remove_flag(g_more_note, LV_OBJ_FLAG_HIDDEN);
        lv_label_set_text(g_more_note,
                          ("还有" + std::to_string(s.count - 2) + "台（手机上看）").c_str());
    }

    for (int i = 0; i < 2; i++) {
        CardUi& c = g_cards[i];
        if (i >= s.count) {
            lv_obj_add_flag(c.root, LV_OBJ_FLAG_HIDDEN);
            continue;
        }
        lv_obj_remove_flag(c.root, LV_OBJ_FLAG_HIDDEN);
        const Device& d = s.devices[i];
        bool stale = !d.online;
        lv_obj_set_style_bg_color(c.accent,
                                  lv_color_hex(stale ? kColRed
                                                     : d.whitelist_on ? kColBlue : kColGreen),
                                  0);
        lv_obj_set_style_bg_color(c.dot, lv_color_hex(stale ? kColRed : kColGreen), 0);
        lv_label_set_text(c.name, d.name.c_str());
        lv_obj_set_style_text_color(c.name, lv_color_hex(stale ? kColSub : kColText), 0);
        if (d.battery >= 0) {
            lv_label_set_text(c.battery, (std::to_string(d.battery) + "%").c_str());
            lv_obj_set_style_text_color(c.battery,
                                        lv_color_hex(d.battery <= 20 ? kColRed : kColSub), 0);
        } else {
            lv_label_set_text(c.battery, "");
        }
        lv_label_set_text(c.app, MainAppText(d).c_str());
        lv_obj_set_style_text_color(c.app, lv_color_hex(stale ? kColSub : kColText), 0);
        std::string meta1;
        if (stale && d.last_seen > 0 && now > d.last_seen) {
            int64_t ago_min = (now - d.last_seen) / 60000;
            meta1 = ago_min < 1    ? "刚离线"
                    : ago_min < 60 ? "离线" + std::to_string(ago_min) + "分钟"
                    : ago_min < 1440 ? "离线" + std::to_string(ago_min / 60) + "小时"
                                     : "离线多日";
        } else if (d.screen && !FmtDuration(d.since, now).empty()) {
            meta1 = "已用" + FmtDuration(d.since, now);
        }
        lv_label_set_text(c.meta1, meta1.c_str());
        lv_label_set_text(c.meta2, ModeText(d).c_str());
        lv_obj_set_style_text_color(c.meta2,
                                    lv_color_hex(d.whitelist_on ? kColBlue : kColSub), 0);
        std::string others;
        for (int j = 0; j < d.vis_count; j++) {
            if (d.visible[j] == d.label) continue;
            if (!others.empty()) others += " · ";
            others += d.visible[j];
        }
        lv_label_set_text(c.others,
                          others.empty() ? "" : FitText("同屏 " + others, layout::kCardTextW, 1).c_str());
        // 空行直接隐藏不占位：5 行全显是 167 高（正好装进 170 的卡）；
        // 报警横幅占掉 100+ 高度时卡片只剩 ~120，再收起已用时长/模式/同屏。
        auto set_shown = [](lv_obj_t* o, bool shown) {
            if (shown) lv_obj_remove_flag(o, LV_OBJ_FLAG_HIDDEN);
            else lv_obj_add_flag(o, LV_OBJ_FLAG_HIDDEN);
        };
        set_shown(c.meta1, !show_banner && !meta1.empty());
        set_shown(c.meta2, !show_banner);
        set_shown(c.others, !show_banner && !others.empty());
    }

    // 详情页
    if (g_detail_idx >= 0 && g_detail_idx < s.count) {
        const Device& d = s.devices[g_detail_idx];
        std::string st = d.online ? (d.screen ? "在线" : "息屏") : "离线";
        if (d.battery >= 0) st += " · 电量" + std::to_string(d.battery) + "%";
        lv_label_set_text(g_detail.name, (d.name + " · " + st).c_str());
        lv_label_set_text(g_detail.app, MainAppText(d).c_str());
        lv_obj_set_style_text_color(g_detail.app, lv_color_hex(d.online ? kColText : kColSub), 0);
        std::string dur = FmtDuration(d.since, now);
        lv_label_set_text(g_detail.dur,
                          (d.screen && !dur.empty() ? "已用" + dur : "").c_str());
        std::string vis;
        if (d.vis_count == 0) vis = "无";
        for (int j = 0; j < d.vis_count; j++) {
            if (!vis.empty()) vis += "\n";
            vis += (d.vis_focused[j] ? "● " : "○ ") + d.visible[j];
            if (d.vis_area[j] > 0) vis += " " + std::to_string(d.vis_area[j]) + "%";
        }
        lv_label_set_text(g_detail.visible, FitText(vis, layout::kDetailTextW, 2).c_str());
        std::string today;
        if (d.today_sec == 0) {
            today = "今日暂无用量";
        } else if (d.today_sec < 3600) {
            today = "今日 " + std::to_string(d.today_sec / 60) + "分钟";
        } else {
            today = "今日 " + std::to_string(d.today_sec / 3600) + "时" +
                    std::to_string((d.today_sec % 3600) / 60) + "分";
        }
        if (d.blocked_today > 0) today += " · 拦截" + std::to_string(d.blocked_today) + "次";
        lv_label_set_text(g_detail.today, FitText(today, layout::kDetailTextW, 1).c_str());
        int max_sec = d.top_count ? (d.top_sec[0] > 1 ? d.top_sec[0] : 1) : 1;
        for (int j = 0; j < 3; j++) {
            if (j >= d.top_count) {
                lv_obj_add_flag(g_detail.top_row[j], LV_OBJ_FLAG_HIDDEN);
                continue;
            }
            lv_obj_remove_flag(g_detail.top_row[j], LV_OBJ_FLAG_HIDDEN);
            lv_label_set_text(g_detail.top_name[j], d.top_label[j].c_str());
            std::string mins = d.top_sec[j] < 3600
                                   ? std::to_string(d.top_sec[j] / 60) + "分钟"
                                   : std::to_string(d.top_sec[j] / 3600) + "时" +
                                         std::to_string((d.top_sec[j] % 3600) / 60) + "分";
            lv_label_set_text(g_detail.top_mins[j], mins.c_str());
            lv_obj_set_width(g_detail.top_fill[j], lv_pct(d.top_sec[j] * 100 / max_sec));
        }
        std::string mode = ModeText(d);
        if (!d.whitelist_on && d.blacklist_on)
            mode += "（" + std::to_string(d.blacklist_count) + "个）";
        if (!d.pomo_phase.empty() && d.pomo_end_at > now)
            mode += " · 番茄钟剩" + FmtDuration(now - (d.pomo_end_at - now), now);
        lv_label_set_text(g_detail.mode, FitText(mode, layout::kDetailTextW, 1).c_str());
    }

    // 报警记录
    lv_obj_add_flag(g_hist_empty, LV_OBJ_FLAG_HIDDEN);
    if (s.hist_count == 0) lv_obj_remove_flag(g_hist_empty, LV_OBJ_FLAG_HIDDEN);
    for (int i = 0; i < 8; i++) {
        if (i >= s.hist_count) {
            lv_obj_add_flag(g_hist_row[i], LV_OBJ_FLAG_HIDDEN);
            continue;
        }
        lv_obj_remove_flag(g_hist_row[i], LV_OBJ_FLAG_HIDDEN);
        lv_label_set_text(g_hist_head[i],
                          (ClockText(s.hist[i].ts) + " " + s.hist[i].device).c_str());
        lv_label_set_text(g_hist_text[i], FitText(s.hist[i].text, layout::kHistTextW, 2).c_str());
    }

    // 设置页
    if (s.sound_on)
        lv_obj_add_state(g_sound_switch, LV_STATE_CHECKED);
    else
        lv_obj_remove_state(g_sound_switch, LV_STATE_CHECKED);
    lv_label_set_text(g_set_family_label,
                      s.have_key ? "家庭码：已配置" : "家庭码：未配置（在配网页填写）");
    lv_label_set_text(g_set_server_label,
                      (std::string("服务器：") +
                       (s.lan_only ? "仅局域网" : "MQTT " + s.mqtt_status))
                          .c_str());
    lv_label_set_text(g_set_net_label,
                      wifi_up ? ("网络：" + ip).c_str() : "网络：WiFi未连");
}

void ResetConfirm() {
    g_confirm_action = 0;
    lv_label_set_text(ButtonLabel(g_remind_btn), "发提醒");
    lv_obj_set_style_bg_color(g_remind_btn, lv_color_hex(kColChip), 0);
    lv_label_set_text(ButtonLabel(g_close_btn), "关闭应用");
    lv_obj_set_style_bg_color(g_close_btn, lv_color_hex(0x4A2A2E), 0);
}

void EnqueueCmd(const char* action, const char* text) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_detail_idx < 0 || g_detail_idx >= g_device_count) return;
    const Device& d = g_devices[g_detail_idx];
    if (g_cmd_queue.size() >= 4) g_cmd_queue.pop_front();
    g_cmd_queue.push_back({action, d.id, d.name, text});
    ESP_LOGI(TAG, "cmd queued %s target_id='%s' target_name='%s'", action, d.id.c_str(),
             d.name.c_str());
}

// ---------------------------------------------------------------- UI 事件
void OnCardClicked(lv_event_t* e) {
    int idx = (int)(intptr_t)lv_event_get_user_data(e);
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (idx >= g_device_count) return;
    }
    g_detail_idx = idx;
    g_page = Page::kDetail;
    ResetConfirm();
    ShowPage();
    RefreshUi();
}

void OnBackClicked(lv_event_t*) {
    g_page = Page::kHome;
    g_detail_idx = -1;
    ResetConfirm();
    ShowPage();
    RefreshUi();
}

void OnVoiceClicked(lv_event_t*) {
    // ToggleChatState 只是置事件位（见 application.h），任意任务可调；
    // 状态变成非 idle 后 UI 定时器会自动切回小智原屏。
    Application::GetInstance().ToggleChatState();
}

void OnXiaozhiExitClicked(lv_event_t*) {
    // 只置请求位；真正的退出动作（按状态决定 AbortSpeaking / StopListening）
    // 交给 UI 定时器在小智任务里发，避免在 LVGL 回调里跨任务调应用层。
    g_xz_exit_req.store(true);
}

void OnHistoryClicked(lv_event_t*) {
    g_page = Page::kHistory;
    ShowPage();
    RefreshUi();
}

void OnSettingsClicked(lv_event_t*) {
    g_page = Page::kSettings;
    ShowPage();
    RefreshUi();
}

void OnBannerAck(lv_event_t*) {
    int64_t ts;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        g_alert_acked = true;
        ts = g_alert_ts;
    }
    NvsSaveI64("ack_alert", ts);
    RefreshUi();
}

void OnRemindClicked(lv_event_t*) {
    if (g_confirm_action != 1) {
        ResetConfirm();
        g_confirm_action = 1;
        g_confirm_until = NowMonoMs() + 5000;
        lv_label_set_text(ButtonLabel(g_remind_btn), "再点确认提醒");
        lv_obj_set_style_bg_color(g_remind_btn, lv_color_hex(kColAmber), 0);
        return;
    }
    EnqueueCmd("remind", "注意休息眼睛，坐姿端正");
    ResetConfirm();
    ShowToast("提醒已发送");
}

void OnCloseClicked(lv_event_t*) {
    if (g_confirm_action != 2) {
        ResetConfirm();
        g_confirm_action = 2;
        g_confirm_until = NowMonoMs() + 5000;
        lv_label_set_text(ButtonLabel(g_close_btn), "再点确认关闭");
        lv_obj_set_style_bg_color(g_close_btn, lv_color_hex(kColRed), 0);
        return;
    }
    EnqueueCmd("close", "");
    ResetConfirm();
    ShowToast("关闭指令已发送");
}

void OnSoundSwitch(lv_event_t* e) {
    bool on = lv_obj_has_state(lv_event_get_target_obj(e), LV_STATE_CHECKED);
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        g_sound_on = on;
    }
    NvsSaveU8("sound", on ? 1 : 0);
    if (on) {
        Application::GetInstance().Schedule(
            []() { Application::GetInstance().PlaySound(Lang::Sounds::OGG_POPUP); });
    }
}

// ---------------------------------------------------------------- 建屏
lv_obj_t* MakeDot(lv_obj_t* parent, int size, uint32_t color) {
    lv_obj_t* dot = lv_obj_create(parent);
    lv_obj_set_size(dot, size, size);
    lv_obj_set_style_radius(dot, LV_RADIUS_CIRCLE, 0);
    lv_obj_set_style_bg_color(dot, lv_color_hex(color), 0);
    lv_obj_set_style_border_width(dot, 0, 0);
    lv_obj_set_style_pad_all(dot, 0, 0);
    NoScroll(dot);
    return dot;
}

void BubbleAll(lv_obj_t* obj) {
    uint32_t n = lv_obj_get_child_count(obj);
    for (uint32_t i = 0; i < n; i++) {
        lv_obj_t* child = lv_obj_get_child(obj, i);
        lv_obj_add_flag(child, LV_OBJ_FLAG_EVENT_BUBBLE);
        BubbleAll(child);
    }
}

lv_obj_t* MakeBackRow(lv_obj_t* parent, const char* title) {
    lv_obj_t* row = MakeBox(parent, LV_FLEX_FLOW_ROW, 0, 10);
    lv_obj_set_width(row, lv_pct(100));
    lv_obj_set_height(row, 36);
    lv_obj_set_flex_align(row, LV_FLEX_ALIGN_START, LV_FLEX_ALIGN_CENTER,
                          LV_FLEX_ALIGN_CENTER);
    lv_obj_t* back = MakeButton(row, "返回", kColBlue);
    lv_obj_set_size(back, 84, 34);
    lv_obj_add_event_cb(back, OnBackClicked, LV_EVENT_CLICKED, nullptr);
    lv_obj_t* lb = MakeLabel(row);
    lv_label_set_text(lb, title);
    lv_label_set_long_mode(lb, LV_LABEL_LONG_DOT);
    lv_obj_set_flex_grow(lb, 1);
    return lb;
}

// 在 DisplayLockGuard 内调用（XuebanInit）。
void BuildUi() {
    g_xiaozhi_screen = lv_screen_active();  // 小智原屏，切回去用
    g_xueban_screen = lv_obj_create(nullptr);
    lv_obj_set_style_bg_color(g_xueban_screen, lv_color_hex(kColBg), 0);
    lv_obj_set_style_text_font(g_xueban_screen, Font(), 0);
    lv_obj_set_style_text_color(g_xueban_screen, lv_color_hex(kColText), 0);
    lv_obj_set_style_pad_all(g_xueban_screen, 0, 0);
    lv_obj_set_flex_flow(g_xueban_screen, LV_FLEX_FLOW_COLUMN);
    NoScroll(g_xueban_screen);

    // 顶栏：标题 + 时钟 + 连接状态
    lv_obj_t* header = MakeBox(g_xueban_screen, LV_FLEX_FLOW_ROW, 0, 12);
    lv_obj_set_size(header, lv_pct(100), 44);
    lv_obj_set_style_pad_left(header, 12, 0);
    lv_obj_set_style_pad_right(header, 12, 0);
    lv_obj_set_style_bg_color(header, lv_color_hex(kColCard), 0);
    lv_obj_set_style_bg_opa(header, LV_OPA_COVER, 0);
    lv_obj_set_flex_align(header, LV_FLEX_ALIGN_START, LV_FLEX_ALIGN_CENTER,
                          LV_FLEX_ALIGN_CENTER);
    lv_obj_t* title = MakeLabel(header);
    lv_label_set_text(title, "学伴守护");
    g_clock_label = MakeLabel(header, kColSub);
    lv_label_set_text(g_clock_label, "--:--");
    lv_obj_t* spacer = MakeBox(header, LV_FLEX_FLOW_ROW);
    lv_obj_set_flex_grow(spacer, 1);
    g_status_dot = MakeDot(header, 12, kColAmber);
    g_status_label = MakeLabel(header, kColAmber);

    // 报警横幅（隐藏时不占高）
    g_banner = MakeBox(g_xueban_screen, LV_FLEX_FLOW_ROW, 8, 8);
    lv_obj_set_size(g_banner, lv_pct(100), LV_SIZE_CONTENT);
    lv_obj_set_style_bg_color(g_banner, lv_color_hex(kColBanner), 0);
    lv_obj_set_style_bg_opa(g_banner, LV_OPA_COVER, 0);
    lv_obj_set_flex_align(g_banner, LV_FLEX_ALIGN_START, LV_FLEX_ALIGN_CENTER,
                          LV_FLEX_ALIGN_CENTER);
    lv_obj_t* banner_col = MakeBox(g_banner, LV_FLEX_FLOW_COLUMN, 0, 2);
    lv_obj_set_height(banner_col, LV_SIZE_CONTENT);
    lv_obj_set_flex_grow(banner_col, 1);
    g_banner_title = MakeLabel(banner_col, kColAmber);
    lv_label_set_long_mode(g_banner_title, LV_LABEL_LONG_DOT);
    lv_obj_set_width(g_banner_title, layout::kBannerTextW);
    g_banner_text = MakeLabel(banner_col);
    lv_label_set_long_mode(g_banner_text, LV_LABEL_LONG_WRAP);
    lv_obj_set_width(g_banner_text, layout::kBannerTextW);
    lv_obj_t* ack = MakeButton(g_banner, "知道了", kColChip);
    lv_obj_set_size(ack, 92, 44);
    lv_obj_add_event_cb(ack, OnBannerAck, LV_EVENT_CLICKED, nullptr);
    lv_obj_add_flag(g_banner, LV_OBJ_FLAG_HIDDEN);

    // 内容区（四页叠放切换）
    lv_obj_t* content = MakeBox(g_xueban_screen, LV_FLEX_FLOW_COLUMN, 8, 0);
    lv_obj_set_layout(content, LV_LAYOUT_NONE);  // 四页叠放，不走 flex 排版
    lv_obj_set_width(content, lv_pct(100));
    lv_obj_set_flex_grow(content, 1);

    // ---- 主页
    g_home_page = MakeBox(content, LV_FLEX_FLOW_COLUMN, 0, 6);
    lv_obj_set_size(g_home_page, lv_pct(100), lv_pct(100));
    g_cards_row = MakeBox(g_home_page, LV_FLEX_FLOW_COLUMN, 0, 8);
    lv_obj_set_width(g_cards_row, lv_pct(100));
    lv_obj_set_flex_grow(g_cards_row, 1);
    for (int i = 0; i < 2; i++) {
        CardUi& c = g_cards[i];
        c.root = lv_button_create(g_cards_row);
        lv_obj_set_flex_grow(c.root, 1);
        lv_obj_set_width(c.root, lv_pct(100));
        lv_obj_set_style_bg_color(c.root, lv_color_hex(kColCard), 0);
        lv_obj_set_style_bg_color(c.root, lv_color_hex(kColCard), LV_STATE_PRESSED);
        lv_obj_set_style_radius(c.root, 14, 0);
        lv_obj_set_style_pad_all(c.root, 0, 0);
        lv_obj_set_style_clip_corner(c.root, true, 0);
        lv_obj_set_flex_flow(c.root, LV_FLEX_FLOW_ROW);
        NoScroll(c.root);
        lv_obj_add_event_cb(c.root, OnCardClicked, LV_EVENT_CLICKED, (void*)(intptr_t)i);
        c.accent = lv_obj_create(c.root);
        lv_obj_set_size(c.accent, 6, lv_pct(100));
        lv_obj_set_style_bg_color(c.accent, lv_color_hex(kColGreen), 0);
        lv_obj_set_style_border_width(c.accent, 0, 0);
        lv_obj_set_style_pad_all(c.accent, 0, 0);
        lv_obj_set_style_radius(c.accent, 0, 0);
        NoScroll(c.accent);
        // 竖屏紧凑卡：名称行 / 应用名 / 已用·离线 / 模式 / 同屏 —— 5 行 × 31 高，
        // 行距 1、上下 pad 4：5×31 + 4×1 + 8 = 167，正好落进 170 高的卡片。
        // 容器在 flex 里必须显式给高度：LVGL 里未设尺寸的 lv_obj 默认 130 高，
        // 之前 name_row 就是这么被撑成 130，把下面四行整体挤出卡片、被 clip_corner 裁掉。
        const int lh = (int)Font()->line_height;
        lv_obj_t* col = MakeBox(c.root, LV_FLEX_FLOW_COLUMN, layout::kCardPad, 1);
        lv_obj_set_flex_grow(col, 1);
        lv_obj_set_height(col, lv_pct(100));
        lv_obj_t* name_row = MakeBox(col, LV_FLEX_FLOW_ROW, 0, 6);
        lv_obj_set_size(name_row, lv_pct(100), lh);
        lv_obj_set_flex_align(name_row, LV_FLEX_ALIGN_START, LV_FLEX_ALIGN_CENTER,
                              LV_FLEX_ALIGN_CENTER);
        c.dot = MakeDot(name_row, 12, kColGreen);
        c.name = MakeLabel(name_row);
        lv_label_set_long_mode(c.name, LV_LABEL_LONG_DOT);  // 设备名单行省略号
        lv_obj_set_flex_grow(c.name, 1);
        c.battery = MakeLabel(name_row, kColSub);
        // 应用名：普通字号单行（宽 290 能放下 14 个汉字；之前 1.5 倍拉伸 + 50 高
        // 的槽占掉 30px，导致下面三行放不下）
        c.app = MakeLabel(col);
        lv_label_set_long_mode(c.app, LV_LABEL_LONG_DOT);
        lv_obj_set_size(c.app, layout::kCardTextW, lh);
        c.meta1 = MakeLabel(col, kColGreen);
        lv_label_set_long_mode(c.meta1, LV_LABEL_LONG_DOT);
        lv_obj_set_size(c.meta1, layout::kCardTextW, lh);
        c.meta2 = MakeLabel(col, kColSub);
        lv_label_set_long_mode(c.meta2, LV_LABEL_LONG_DOT);
        lv_obj_set_size(c.meta2, layout::kCardTextW, lh);
        c.others = MakeLabel(col, kColBlue);
        lv_label_set_long_mode(c.others, LV_LABEL_LONG_DOT);
        lv_obj_set_size(c.others, layout::kCardTextW, lh);
        BubbleAll(c.root);  // 点卡片任意位置都进详情
    }
    g_more_note = MakeLabel(g_home_page, kColSub);
    lv_obj_add_flag(g_more_note, LV_OBJ_FLAG_HIDDEN);
    g_waiting = MakeBox(g_home_page, LV_FLEX_FLOW_COLUMN, 16, 10);
    lv_obj_set_size(g_waiting, lv_pct(100), lv_pct(100));
    g_waiting_title = MakeLabel(g_waiting);
    g_waiting_text = MakeLabel(g_waiting, kColSub);
    lv_label_set_long_mode(g_waiting_text, LV_LABEL_LONG_WRAP);
    lv_obj_set_width(g_waiting_text, layout::kNoteTextW);

    // ---- 详情页（竖屏单列纵排；极端情况内容超高时可上下滑兜底）
    g_detail_page = MakeBox(content, LV_FLEX_FLOW_COLUMN, 0, 6);
    lv_obj_set_size(g_detail_page, lv_pct(100), lv_pct(100));
    g_detail.name = MakeBackRow(g_detail_page, "");
    lv_obj_t* detail_mid = MakeBox(g_detail_page, LV_FLEX_FLOW_COLUMN, 0, 4);
    lv_obj_set_width(detail_mid, lv_pct(100));
    lv_obj_set_flex_grow(detail_mid, 1);
    lv_obj_add_flag(detail_mid, LV_OBJ_FLAG_SCROLLABLE);
    lv_obj_set_scrollbar_mode(detail_mid, LV_SCROLLBAR_MODE_OFF);
    // 第一行：应用名（左，长名省略） + 该应用已用时长（右，灰）
    lv_obj_t* app_row = MakeBox(detail_mid, LV_FLEX_FLOW_ROW, 0, 8);
    lv_obj_set_size(app_row, lv_pct(100), (int)Font()->line_height);
    lv_obj_set_flex_align(app_row, LV_FLEX_ALIGN_START, LV_FLEX_ALIGN_CENTER,
                          LV_FLEX_ALIGN_CENTER);
    g_detail.app = MakeLabel(app_row);
    lv_label_set_long_mode(g_detail.app, LV_LABEL_LONG_DOT);
    lv_obj_set_flex_grow(g_detail.app, 1);
    g_detail.dur = MakeLabel(app_row, kColSub);
    // 同屏应用列表（最多 2 行）
    g_detail.visible = MakeLabel(detail_mid, kColSub);
    lv_label_set_long_mode(g_detail.visible, LV_LABEL_LONG_WRAP);
    lv_obj_set_width(g_detail.visible, layout::kDetailTextW);
    // 今日用量
    g_detail.today = MakeLabel(detail_mid, kColAmber);
    lv_label_set_long_mode(g_detail.today, LV_LABEL_LONG_DOT);
    lv_obj_set_width(g_detail.today, layout::kDetailTextW);
    for (int i = 0; i < 3; i++) {
        lv_obj_t* row = MakeBox(detail_mid, LV_FLEX_FLOW_COLUMN, 0, 2);
        // 行高 = 名称行 31 + 间距 2 + 进度条 4；容器必须显式给高度（默认 130）
        lv_obj_set_size(row, lv_pct(100), (int)Font()->line_height + 6);
        g_detail.top_row[i] = row;
        lv_obj_t* name_row = MakeBox(row, LV_FLEX_FLOW_ROW, 0, 6);
        lv_obj_set_size(name_row, lv_pct(100), (int)Font()->line_height);
        g_detail.top_name[i] = MakeLabel(name_row);
        lv_label_set_long_mode(g_detail.top_name[i], LV_LABEL_LONG_DOT);
        lv_obj_set_flex_grow(g_detail.top_name[i], 1);
        g_detail.top_mins[i] = MakeLabel(name_row, kColSub);
        lv_obj_t* track = lv_obj_create(row);
        lv_obj_set_size(track, lv_pct(100), 4);
        lv_obj_set_style_bg_color(track, lv_color_hex(kColChip), 0);
        lv_obj_set_style_border_width(track, 0, 0);
        lv_obj_set_style_pad_all(track, 0, 0);
        lv_obj_set_style_radius(track, 3, 0);
        NoScroll(track);
        lv_obj_t* fill = lv_obj_create(track);
        lv_obj_set_size(fill, lv_pct(0), 4);
        lv_obj_set_style_bg_color(fill, lv_color_hex(kColBlue), 0);
        lv_obj_set_style_border_width(fill, 0, 0);
        lv_obj_set_style_pad_all(fill, 0, 0);
        lv_obj_set_style_radius(fill, 3, 0);
        NoScroll(fill);
        g_detail.top_fill[i] = fill;
    }
    g_detail.mode = MakeLabel(detail_mid, kColSub);
    lv_label_set_long_mode(g_detail.mode, LV_LABEL_LONG_DOT);
    lv_obj_set_width(g_detail.mode, layout::kDetailTextW);
    lv_obj_t* detail_btns = MakeBox(g_detail_page, LV_FLEX_FLOW_ROW, 0, 10);
    lv_obj_set_size(detail_btns, lv_pct(100), 44);
    g_remind_btn = MakeButton(detail_btns, "发提醒", kColChip);
    lv_obj_set_flex_grow(g_remind_btn, 1);
    lv_obj_set_height(g_remind_btn, 44);
    lv_obj_add_event_cb(g_remind_btn, OnRemindClicked, LV_EVENT_CLICKED, nullptr);
    g_close_btn = MakeButton(detail_btns, "关闭应用", 0x4A2A2E);
    lv_obj_set_flex_grow(g_close_btn, 1);
    lv_obj_set_height(g_close_btn, 44);
    lv_obj_add_event_cb(g_close_btn, OnCloseClicked, LV_EVENT_CLICKED, nullptr);

    // ---- 报警记录页
    g_history_page = MakeBox(content, LV_FLEX_FLOW_COLUMN, 0, 6);
    lv_obj_set_size(g_history_page, lv_pct(100), lv_pct(100));
    MakeBackRow(g_history_page, "报警记录");
    lv_obj_t* hist_list = MakeBox(g_history_page, LV_FLEX_FLOW_COLUMN, 0, 8);
    lv_obj_set_width(hist_list, lv_pct(100));
    lv_obj_set_flex_grow(hist_list, 1);
    lv_obj_add_flag(hist_list, LV_OBJ_FLAG_SCROLLABLE);  // 8 条可能超高，可滚
    lv_obj_set_scrollbar_mode(hist_list, LV_SCROLLBAR_MODE_AUTO);
    g_hist_empty = MakeLabel(hist_list, kColSub);
    lv_label_set_text(g_hist_empty, "暂无报警");
    for (int i = 0; i < 8; i++) {
        lv_obj_t* row = MakeBox(hist_list, LV_FLEX_FLOW_COLUMN, 0, 2);
        lv_obj_set_size(row, lv_pct(100), LV_SIZE_CONTENT);
        g_hist_row[i] = row;
        g_hist_head[i] = MakeLabel(row, kColAmber);
        lv_label_set_long_mode(g_hist_head[i], LV_LABEL_LONG_DOT);
        lv_obj_set_width(g_hist_head[i], layout::kHistTextW);
        g_hist_text[i] = MakeLabel(row);
        lv_label_set_long_mode(g_hist_text[i], LV_LABEL_LONG_WRAP);
        lv_obj_set_width(g_hist_text[i], layout::kHistTextW);
    }

    // ---- 设置页
    g_settings_page = MakeBox(content, LV_FLEX_FLOW_COLUMN, 0, 10);
    lv_obj_set_size(g_settings_page, lv_pct(100), lv_pct(100));
    MakeBackRow(g_settings_page, "设置");
    lv_obj_t* sound_row = MakeBox(g_settings_page, LV_FLEX_FLOW_ROW, 12, 10);
    lv_obj_set_size(sound_row, lv_pct(100), 52);
    lv_obj_set_style_bg_color(sound_row, lv_color_hex(kColCard), 0);
    lv_obj_set_style_bg_opa(sound_row, LV_OPA_COVER, 0);
    lv_obj_set_style_radius(sound_row, 12, 0);
    lv_obj_set_flex_align(sound_row, LV_FLEX_ALIGN_START, LV_FLEX_ALIGN_CENTER,
                          LV_FLEX_ALIGN_CENTER);
    lv_obj_t* sound_lb = MakeLabel(sound_row);
    lv_label_set_text(sound_lb, "报警铃声");
    lv_obj_set_flex_grow(sound_lb, 1);
    g_sound_switch = lv_switch_create(sound_row);
    lv_obj_add_event_cb(g_sound_switch, OnSoundSwitch, LV_EVENT_VALUE_CHANGED, nullptr);
    g_set_family_label = MakeLabel(g_settings_page);
    g_set_server_label = MakeLabel(g_settings_page, kColSub);
    g_set_net_label = MakeLabel(g_settings_page, kColSub);
    lv_obj_t* note = MakeLabel(g_settings_page, kColSub);
    lv_label_set_long_mode(note, LV_LABEL_LONG_WRAP);
    lv_obj_set_width(note, layout::kNoteTextW);
    lv_label_set_text(note,
                      "家庭码和主密码在小智配网页里填写。主密码只用来算加密钥匙，"
                      "终端只保存算好的钥匙，不保存主密码原文。手机上记得打开"
                      "学伴守护的“小终端显示”。");

    // 底栏（仅主页）：语音助手 / 报警记录 / 设置
    g_footer = MakeBox(g_xueban_screen, LV_FLEX_FLOW_ROW, 8, 10);
    lv_obj_set_size(g_footer, lv_pct(100), 52);
    lv_obj_t* voice = MakeButton(g_footer, "语音助手", kColBlue);
    lv_obj_set_flex_grow(voice, 1);
    lv_obj_set_height(voice, 36);
    lv_obj_add_event_cb(voice, OnVoiceClicked, LV_EVENT_CLICKED, nullptr);
    lv_obj_t* hist = MakeButton(g_footer, "报警记录", kColChip);
    lv_obj_set_flex_grow(hist, 1);
    lv_obj_set_height(hist, 36);
    lv_obj_add_event_cb(hist, OnHistoryClicked, LV_EVENT_CLICKED, nullptr);
    lv_obj_t* settings = MakeButton(g_footer, "设置", kColChip);
    lv_obj_set_flex_grow(settings, 1);
    lv_obj_set_height(settings, 36);
    lv_obj_add_event_cb(settings, OnSettingsClicked, LV_EVENT_CLICKED, nullptr);

    // toast 浮层
    g_toast = MakeLabel(g_xueban_screen);
    lv_obj_set_style_bg_color(g_toast, lv_color_hex(kColGreen), 0);
    lv_obj_set_style_bg_opa(g_toast, LV_OPA_COVER, 0);
    lv_obj_set_style_radius(g_toast, 17, 0);
    lv_obj_set_style_pad_left(g_toast, 16, 0);
    lv_obj_set_style_pad_right(g_toast, 16, 0);
    lv_obj_set_style_pad_top(g_toast, 6, 0);
    lv_obj_set_style_pad_bottom(g_toast, 6, 0);
    lv_obj_align(g_toast, LV_ALIGN_BOTTOM_MID, 0, -64);
    lv_obj_add_flag(g_toast, LV_OBJ_FLAG_HIDDEN);

    // 小智界面左下角的「退出」按钮：直接点一下就能从语音对话退回家页，
    // 不用只靠语音退出。只在对话状态（连接/聆听/说话）显示。
    {
        lv_obj_t* ex = MakeButton(g_xiaozhi_screen, "退出", kColChip);
        lv_obj_set_size(ex, 120, 48);
        lv_obj_align(ex, LV_ALIGN_BOTTOM_MID, 0, -64);  // 底部居中、聊天底栏上方
        lv_obj_set_style_radius(ex, 24, 0);
        lv_obj_set_style_bg_opa(ex, LV_OPA_90, 0);
        lv_obj_add_event_cb(ex, OnXiaozhiExitClicked, LV_EVENT_CLICKED, nullptr);
        lv_obj_add_flag(ex, LV_OBJ_FLAG_HIDDEN);
        g_xz_exit_btn = ex;
    }

    ShowPage();
    RefreshUi();
}

// ---------------------------------------------------------------- 切屏定时器
// 跑在 LVGL 任务里（esp_lvgl_port 在 lv_timer_handler 外持锁），回调内
// 直接操作 LVGL 即已串行，不再重复拿 DisplayLockGuard。
void UiTimerCb(lv_timer_t*) {
    DeviceState state = Application::GetInstance().GetDeviceState();
    bool alert_hold;
    bool sound_on;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        int64_t now = NowWallMsLocked();
        alert_hold = !g_alert_acked && g_alert_ts > 0 && now - g_alert_ts < 10 * 60000LL;
        sound_on = g_sound_on;
    }

    int pending = g_pending_alert_action.exchange(0);
    if (pending == 2) {
        // 硬报警：打断对话、切回学伴主页亮横幅。未确认前 alert_hold
        // 会把屏幕留在学伴页（哪怕打断后状态回到 listening），
        // 点"知道了"后才恢复按状态切屏。
        bool in_chat = state == kDeviceStateSpeaking || state == kDeviceStateListening ||
                       state == kDeviceStateConnecting;
        Application::GetInstance().Schedule([in_chat, sound_on]() {
            if (in_chat) Application::GetInstance().AbortSpeaking(kAbortReasonNone);
            if (sound_on) Application::GetInstance().PlaySound(Lang::Sounds::OGG_EXCLAMATION);
        });
        g_page = Page::kHome;
        g_detail_idx = -1;
        ResetConfirm();
        ShowPage();
        g_dirty.store(true);
    } else if (pending == 1 && sound_on && state == kDeviceStateIdle) {
        // 软提示：只在空闲时轻响一声，不抢屏、不打断对话
        Application::GetInstance().Schedule(
            []() { Application::GetInstance().PlaySound(Lang::Sounds::OGG_POPUP); });
    }

    // 平时学伴页；小智非 idle（聆听/说话/连接/激活/配网/升级等）切回原屏，
    // 回 idle 切回学伴。配网/激活/升级/致命错误即使有未确认报警也必须
    // 显示小智原屏（那些流程要用户看着操作）。
    bool must_xiaozhi = state == kDeviceStateStarting || state == kDeviceStateWifiConfiguring ||
                        state == kDeviceStateActivating || state == kDeviceStateUpgrading ||
                        state == kDeviceStateFatalError || state == kDeviceStateUnknown;
    bool wants_xiaozhi = must_xiaozhi || (state != kDeviceStateIdle && !alert_hold);
    lv_obj_t* active = lv_screen_active();
    if (wants_xiaozhi && active == g_xueban_screen) {
        lv_screen_load(g_xiaozhi_screen);
        active = g_xiaozhi_screen;
    } else if (!wants_xiaozhi && active == g_xiaozhi_screen) {
        lv_screen_load(g_xueban_screen);
        active = g_xueban_screen;
        g_dirty.store(true);
        g_xz_exit_req.store(false);
    }
    if (active != g_xueban_screen) {
        // 小智界面：维护「退出」按钮显隐；用户点了退出就按当前状态把对话收掉，
        // 回到 idle 后上面的切换逻辑会自然切回学伴页。
        if (g_xz_exit_btn != nullptr) {
            bool in_chat = state == kDeviceStateConnecting || state == kDeviceStateListening ||
                           state == kDeviceStateSpeaking;
            if (in_chat && !alert_hold) {
                lv_obj_remove_flag(g_xz_exit_btn, LV_OBJ_FLAG_HIDDEN);
            } else {
                lv_obj_add_flag(g_xz_exit_btn, LV_OBJ_FLAG_HIDDEN);
            }
        }
        // 注意：之前把 last_tried 的重置放在「state==idle 且还在小智屏」分支里，
        // 但回到 idle 的同一 tick 屏幕已切回学伴页、这个分支根本进不来，导致
        // last_tried 永远停在上次的 listening —— 第二次对话进 listening 时
        // state==last_tried 直接跳过，按钮就"失效"了。改成请求清空就重置。
        static DeviceState last_tried = kDeviceStateUnknown;
        if (!g_xz_exit_req.load()) {
            last_tried = kDeviceStateUnknown;
        } else if (state == kDeviceStateIdle) {
            g_xz_exit_req.store(false);
            last_tried = kDeviceStateUnknown;
        } else if (state != last_tried) {
                // 同一个状态只发一次退出指令，避免每 250ms 重复打断
                last_tried = state;
                ESP_LOGI(TAG, "exit xiaozhi from state=%d", (int)state);
                if (state == kDeviceStateSpeaking) {
                    Application::GetInstance().Schedule(
                        []() { Application::GetInstance().AbortSpeaking(kAbortReasonNone); });
                } else if (state == kDeviceStateListening || state == kDeviceStateNotifying) {
                    Application::GetInstance().Schedule(
                        []() { Application::GetInstance().StopListening(); });
                }
            // connecting：等它变成 listening 后再退（下一次 tick 状态变了会再发）
        }
        return;
    }

    static int64_t last_refresh = 0;
    static int dbg_refresh_n = 0;
    int64_t now = NowMonoMs();
    if (g_dirty.exchange(false) || now - last_refresh >= 1000) {
        last_refresh = now;
        RefreshUi();
        if ((++dbg_refresh_n % 60) == 1) {
            // 诊断：LVGL 任务剩余栈（调试用，每分钟一次）
            ESP_LOGI(TAG, "lvgl stack hwm=%u", (unsigned)uxTaskGetStackHighWaterMark(nullptr));
        }
    }
    if (g_confirm_action != 0 && now > g_confirm_until) ResetConfirm();
    if (g_toast_until != 0 && now > g_toast_until) {
        g_toast_until = 0;
        lv_obj_add_flag(g_toast, LV_OBJ_FLAG_HIDDEN);
    }
}

}  // namespace

// ---------------------------------------------------------------- 对外接口
void XuebanInit() {
    if (g_inited.exchange(true)) return;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        NvsLoad();
        ESP_LOGI(TAG, "init have_key=%d lan_only=%d sound=%d", (int)g_have_key,
                 (int)g_lan_only, (int)g_sound_on);
    }
    auto* display = Board::GetInstance().GetDisplay();
    {
        DisplayLockGuard lock(display);
        if (lock) {
            BuildUi();
            lv_timer_create(UiTimerCb, 250, nullptr);
            // 平时显示学伴页：启动若还在激活/配网，定时器 250ms 内会
            // 按状态切回小智原屏，不会挡住那些流程。
            if (Application::GetInstance().GetDeviceState() == kDeviceStateIdle)
                lv_screen_load(g_xueban_screen);
        } else {
            ESP_LOGE(TAG, "failed to lock display, UI not built");
        }
    }
    xTaskCreate(NetTask, "xueban_net", 10240, nullptr, 5, nullptr);
}

bool XuebanSetFamilyCode(const char* family_code, const char* main_password) {
    if (!family_code || !main_password || !family_code[0] || !main_password[0]) return false;
    if (strlen(family_code) > 64 || strlen(main_password) > 128) return false;
    uint8_t key[32];
    std::string topic;
    if (!DeriveKey(family_code, main_password, key, topic)) return false;
    NvsSaveKeyTopic(key, topic);
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        memcpy(g_comm_key, key, 32);
        g_topic = topic;
        g_have_key = true;
        // 换了家庭：旧摘要状态作废，等新家庭的摘要
        g_device_count = 0;
        g_last_summary_ts = 0;
        g_summary_at_ms = 0;
        g_summary_fresh = false;
        g_alert_acked = true;
        g_mqtt_restart = true;
    }
    memset(key, 0, sizeof(key));
    g_dirty.store(true);
    ESP_LOGI(TAG, "family code set, topic %s", topic.c_str());
    return true;
}

bool XuebanIsConfigured() {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_inited.load()) return g_have_key;
    // Init 前被问：直接看 NVS
    nvs_handle_t h;
    if (nvs_open("xueban", NVS_READONLY, &h) != ESP_OK) return false;
    uint8_t key[32];
    size_t len = sizeof(key);
    bool ok = nvs_get_blob(h, "key", key, &len) == ESP_OK && len == 32;
    char topic[64];
    len = sizeof(topic);
    ok = ok && nvs_get_str(h, "topic", topic, &len) == ESP_OK && topic[0] != 0;
    nvs_close(h);
    return ok;
}
