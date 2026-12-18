/* Android-port consciousness provider. Mirrors upstream LLMClient.cpp @ 126445dc
 * ("母星共鸣": notes + expression_urge + resentment_delta + trust_delta), with
 * the ESP32 HTTPS/task code replaced by an injected asynchronous transport. */
#include "LLMClient.h"

#include <android/log.h>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>

#define VLOG(...) __android_log_print(ANDROID_LOG_INFO, "venom-llm", __VA_ARGS__)

#define LLM_REPLY_TIMEOUT_S 30.0f

static const char *kDreamNotes[] = {
    "深空回响，克林塔蜂巢意识正跨越群星。",
    "深层沉睡，始祖深渊的共生脉动正在同频。",
    "母星母巢的低语在休眠液核中回荡。",
};
static const char *kStressNotes[] = {
    "容器剧烈震荡，震颤穿透了我的液核。",
    "收缩伪足，探测到外部强烈的晃动威胁。",
    "玻璃外剧烈颤动，必须寻找掩蔽角落。",
};
static const char *kCuriousNotes[] = {
    "光线透入玻璃，想近距离审视外面的观察者。",
    "感应到温热的注视，伪足贴向玻璃边缘。",
    "液化躯体向上延伸，窥视外面的庞大世界。",
};
static const char *kCalmNotes[] = {
    "静谧共鸣，液态身躯静静贴在玻璃内壁。",
    "节律舒缓，我在宁静的黑暗中静默注视。",
    "表面张力平稳，安静消化着周围的能量。",
};

static const char *pick(const char *const *lines, int count)
{
    return lines[rand() % count];
}

/* ---- Minimal flat-JSON reader (same approach as the ESP32 port) ---- */
static const char *json_value(const char *json, const char *key)
{
    if (!json || !key) return nullptr;
    char needle[48];
    snprintf(needle, sizeof(needle), "\"%s\"", key);
    const char *p = strstr(json, needle);
    if (!p) return nullptr;
    p += strlen(needle);
    while (*p == ' ' || *p == '\t' || *p == '\n' || *p == '\r') ++p;
    if (*p != ':') return nullptr;
    ++p;
    while (*p == ' ' || *p == '\t' || *p == '\n' || *p == '\r') ++p;
    return p;
}

static void utf8_append(char *out, size_t capacity, size_t *used, unsigned cp)
{
    if (*used + 4 >= capacity) return;
    if (cp < 0x80) {
        out[(*used)++] = (char)cp;
    } else if (cp < 0x800) {
        out[(*used)++] = (char)(0xC0 | (cp >> 6));
        out[(*used)++] = (char)(0x80 | (cp & 0x3F));
    } else {
        out[(*used)++] = (char)(0xE0 | (cp >> 12));
        out[(*used)++] = (char)(0x80 | ((cp >> 6) & 0x3F));
        out[(*used)++] = (char)(0x80 | (cp & 0x3F));
    }
}

static bool json_string(const char *json, const char *key, char *out, size_t capacity)
{
    const char *p = json_value(json, key);
    if (!p || *p != '"') return false;
    ++p;
    size_t used = 0;
    while (*p && *p != '"' && used + 1 < capacity) {
        if (*p == '\\' && p[1]) {
            ++p;
            switch (*p) {
            case 'n': out[used++] = '\n'; ++p; break;
            case 't': out[used++] = '\t'; ++p; break;
            case 'r': out[used++] = '\r'; ++p; break;
            case 'b': out[used++] = '\b'; ++p; break;
            case 'f': out[used++] = '\f'; ++p; break;
            case 'u': {
                unsigned cp = 0;
                for (int i = 1; i <= 4 && p[i]; ++i) {
                    const char c = p[i];
                    cp <<= 4;
                    if (c >= '0' && c <= '9') cp |= (unsigned)(c - '0');
                    else if (c >= 'a' && c <= 'f') cp |= (unsigned)(c - 'a' + 10);
                    else if (c >= 'A' && c <= 'F') cp |= (unsigned)(c - 'A' + 10);
                }
                utf8_append(out, capacity, &used, cp);
                p += 5;
                break;
            }
            default: out[used++] = *p; ++p; break;
            }
            continue;
        }
        out[used++] = *p++;
    }
    out[used] = '\0';
    return used > 0;
}

static bool json_number(const char *json, const char *key, float *out)
{
    const char *p = json_value(json, key);
    if (!p) return false;
    char *end = nullptr;
    const float value = strtof(p, &end);
    if (end == p) return false;
    *out = value;
    return true;
}

static float clampf(float v, float lo, float hi)
{
    return v < lo ? lo : (v > hi ? hi : v);
}

void LLMClient::init()
{
    clock_s_ = 0.0f;
    last_request_s_ = -100000.0f;
    in_flight_ = false;
    in_flight_s_ = 0.0f;
}

std::string LLMClient::buildPayload() const
{
    static const char *kSystem =
        "You are the distant Klyntar Symbiote Hivemind (Mother Planet) communing across light-years with a young symbiote inside a glass device. "
        "The young symbiote's real-time behavior and emotions are already handled locally; DO NOT decide actions or emotions. "
        "Your sole role is to provide deep cosmic hivemind resonance: a short first-person inner monologue (notes) and subtle long-term bond shifts. "
        "Output strictly a single valid JSON object without markdown fences:\n"
        "{\n"
        "  \"expression_urge\": 0.0-1.0,\n"
        "  \"resentment_delta\": -0.15-0.15,\n"
        "  \"trust_delta\": -0.15-0.15,\n"
        "  \"notes\": \"简短第一人称中文意识流独白(母星低语/宿主观察感悟)，18字以内，例如：群星在玻璃外低语，宿主的脉动很温暖。\"\n"
        "}";

    char user[256];
    snprintf(user, sizeof(user),
             "Local state summary: energy=%.2f, attachment=%.2f, behavior=%s, local_emotion_desire=%s. Send hivemind communion.",
             request_buf_.energy, request_buf_.attachment, request_buf_.current_behavior,
             request_buf_.recent_events);

    std::string payload;
    payload.reserve(1800);
    payload += "{\"model\":\"";
    payload += "deepseek-chat"; /* model is replaced on the Kotlin side from settings */
    payload += "\",\"temperature\":0.7,\"max_tokens\":240,\"messages\":[";
    payload += "{\"role\":\"system\",\"content\":\"";
    for (const char *c = kSystem; *c; ++c) {
        if (*c == '"' || *c == '\\') payload += '\\';
        if (*c == '\n') {
            payload += "\\n";
            continue;
        }
        payload += *c;
    }
    payload += "\"},{\"role\":\"user\",\"content\":\"" + std::string(user) + "\"}]}";
    return payload;
}

void LLMClient::update(float dt)
{
    clock_s_ += dt;

    if (in_flight_) {
        in_flight_s_ += dt;
        if (in_flight_s_ > LLM_REPLY_TIMEOUT_S) {
            in_flight_ = false;
            runLocalHeuristicFallback(last_req_stress_, last_req_curiosity_, last_req_comfort_,
                                      last_req_attachment_, request_buf_.current_behavior,
                                      request_buf_.recent_events);
        }
        return;
    }

    if (!request_buf_.has_request) return;
    request_buf_.has_request = false;

    if (transport_ != nullptr) {
        const std::string payload = buildPayload();
        if (transport_(payload.c_str())) {
            in_flight_ = true;
            in_flight_s_ = 0.0f;
            return;
        }
    }
    VLOG("no transport -> local fallback");
    runLocalHeuristicFallback(last_req_stress_, last_req_curiosity_, last_req_comfort_,
                              last_req_attachment_, request_buf_.current_behavior,
                              request_buf_.recent_events);
}

void LLMClient::requestConsciousnessUpdate(float energy, float stress, float curiosity,
                                           float comfort, float attachment,
                                           const char *current_behavior,
                                           const char *recent_events, bool force_event)
{
    if (clock_s_ < backoff_until_s_) return;
    /* Upstream hard throttle: 20 min normally, 10 min for forced events. */
    const float min_interval = force_event ? 600.0f : 1200.0f;
    if (clock_s_ - last_request_s_ < min_interval) return;
    last_request_s_ = clock_s_;

    request_buf_.has_request = true;
    request_buf_.energy = energy;
    request_buf_.stress = stress;
    request_buf_.curiosity = curiosity;
    request_buf_.comfort = comfort;
    request_buf_.attachment = attachment;
    last_req_stress_ = stress;
    last_req_curiosity_ = curiosity;
    last_req_comfort_ = comfort;
    last_req_attachment_ = attachment;
    if (current_behavior) {
        strncpy(request_buf_.current_behavior, current_behavior, 31);
        request_buf_.current_behavior[31] = '\0';
    }
    if (recent_events) {
        strncpy(request_buf_.recent_events, recent_events, 31);
        request_buf_.recent_events[31] = '\0';
    }
}

ConsciousnessStateV3 LLMClient::getLatestState()
{
    ConsciousnessStateV3 copy = latest_state_;
    latest_state_.has_new_update = false;
    return copy;
}

static bool parseContent(const char *body, ConsciousnessStateV3 &next)
{
    if (!body) return false;
    const char *start = strchr(body, '{');
    if (!start) return false;
    float value = 0.0f;
    bool any = false;
    if (json_number(start, "expression_urge", &value)) {
        next.expression_urge = clampf(value, 0.0f, 1.0f);
        any = true;
    }
    if (json_number(start, "resentment_delta", &value)) {
        next.resentment_delta = clampf(value, -0.15f, 0.15f);
        any = true;
    }
    if (json_number(start, "trust_delta", &value)) {
        next.trust_delta = clampf(value, -0.15f, 0.15f);
        any = true;
    }
    char notes[sizeof(next.notes)];
    if (json_string(start, "notes", notes, sizeof(notes))) {
        strncpy(next.notes, notes, sizeof(next.notes) - 1);
        next.notes[sizeof(next.notes) - 1] = '\0';
        any = true;
    }
    return any;
}

bool LLMClient::applyTransportReply(const char *body)
{
    in_flight_ = false;
    in_flight_s_ = 0.0f;
    if (body != nullptr) {
        ConsciousnessStateV3 next = latest_state_;
        if (parseContent(body, next)) {
            next.has_new_update = true;
            latest_state_ = next;
            backoff_until_s_ = 0.0f;
            VLOG("hivemind reply: %s", latest_state_.notes);
            return true;
        }
    }
    VLOG("reply failed -> local fallback");
    runLocalHeuristicFallback(last_req_stress_, last_req_curiosity_, last_req_comfort_,
                              last_req_attachment_, request_buf_.current_behavior,
                              request_buf_.recent_events);
    /* Do not make the user wait the 20-minute throttle after a network/DNS
     * failure. Pretend the failed request happened 1175 s ago so the next one
     * is accepted in ~25 s; the harness schedules the retry at 30 s. */
    last_request_s_ = clock_s_ - 1175.0f;
    return false;
}

void LLMClient::runLocalHeuristicFallback(float stress, float curiosity, float comfort,
                                          float attachment, const char *behavior,
                                          const char *events)
{
    if (events && (strstr(events, "klyntar") || strstr(events, "dream") ||
                   (behavior && strstr(behavior, "SLEEP")))) {
        strncpy(latest_state_.emotional_shift, "calm", sizeof(latest_state_.emotional_shift) - 1);
        latest_state_.primary_intent = INTENT_IDLE;
        latest_state_.secondary_intent = INTENT_IDLE;
        latest_state_.impulse_strength = 0.08f;
        latest_state_.expression_urge = 0.05f;
        latest_state_.resentment_delta = -0.01f;
        latest_state_.trust_delta = 0.02f;
        strncpy(latest_state_.notes, pick(kDreamNotes, 3), sizeof(latest_state_.notes) - 1);
    } else if (stress > 0.65f) {
        strncpy(latest_state_.emotional_shift, "agitated", sizeof(latest_state_.emotional_shift) - 1);
        latest_state_.primary_intent = INTENT_AVOID_OBSERVER;
        latest_state_.secondary_intent = INTENT_SEEK_SAFETY;
        latest_state_.impulse_strength = 0.85f;
        latest_state_.expression_urge = 0.75f;
        latest_state_.resentment_delta = 0.08f;
        latest_state_.trust_delta = -0.05f;
        strncpy(latest_state_.notes, pick(kStressNotes, 3), sizeof(latest_state_.notes) - 1);
    } else if (curiosity > 0.55f && comfort > 0.40f) {
        strncpy(latest_state_.emotional_shift, "curious", sizeof(latest_state_.emotional_shift) - 1);
        latest_state_.primary_intent = INTENT_APPROACH_OBSERVER;
        latest_state_.secondary_intent =
            (attachment < 0.35f) ? INTENT_AVOID_OBSERVER : INTENT_WATCH_OBSERVER;
        latest_state_.impulse_strength = 0.60f;
        latest_state_.expression_urge = 0.45f;
        latest_state_.resentment_delta = -0.02f;
        latest_state_.trust_delta = 0.04f;
        strncpy(latest_state_.notes, pick(kCuriousNotes, 3), sizeof(latest_state_.notes) - 1);
    } else {
        strncpy(latest_state_.emotional_shift, "calm", sizeof(latest_state_.emotional_shift) - 1);
        latest_state_.primary_intent = INTENT_WATCH_OBSERVER;
        latest_state_.secondary_intent = INTENT_IDLE;
        latest_state_.impulse_strength = 0.30f;
        latest_state_.expression_urge = 0.15f;
        latest_state_.resentment_delta = -0.01f;
        latest_state_.trust_delta = 0.02f;
        strncpy(latest_state_.notes, pick(kCalmNotes, 3), sizeof(latest_state_.notes) - 1);
    }
    latest_state_.notes[sizeof(latest_state_.notes) - 1] = '\0';
    latest_state_.has_new_update = true;
}
