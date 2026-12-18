/* Android-port consciousness state provider.
 *
 * Upstream this is an ESP32 HTTPS client that periodically asks the "Mother
 * Planet" LLM for a short inner monologue. Here the transport is injected so
 * the HTTP/TLS work lives on the Kotlin side; without a transport every request
 * is answered by the local heuristics (same as upstream offline fallback).
 *
 * Structure follows upstream LLMClient.h @ 126445dc; the networking task,
 * WiFi and ConfigManager dependencies were replaced by the injected transport.
 */
#pragma once
#include <string>

#include "arduino_shim.h"
#include "config.h"

struct ConsciousnessStateV3 {
    char emotional_shift[32] = "calm";
    V3Intent primary_intent = INTENT_WATCH_OBSERVER;
    V3Intent secondary_intent = INTENT_IDLE;
    char focus_target[32] = "observer";
    float impulse_strength = 0.3f;
    float expression_urge = 0.15f;
    float social_openness = 0.35f;
    float resentment_delta = 0.0f;
    float trust_delta = 0.02f;
    char notes[160] = "我们感知到了玻璃容器，以及外面的观察者。";
    bool has_new_update = false;
};

struct LLMRequestBuffer {
    bool has_request = false;
    float energy = 0.8f;
    float stress = 0.1f;
    float curiosity = 0.5f;
    float comfort = 0.8f;
    float attachment = 0.2f;
    char current_behavior[32] = "IDLE";
    char recent_events[32] = "calm";
};

/* Returns true when the payload was accepted for a later asynchronous reply. */
typedef bool (*LLMTransport)(const char *payload);

class LLMClient {
public:
    LLMClient() {}
    void init();
    void update(float dt);

    void requestConsciousnessUpdate(float energy, float stress, float curiosity, float comfort,
                                    float attachment, const char *current_behavior,
                                    const char *recent_events, bool force_event = false);

    ConsciousnessStateV3 getLatestState();
    const char *getLatestNotes() const { return latest_state_.notes; }

    void seedState(const ConsciousnessStateV3 &state) { latest_state_ = state; }

    void setTransport(LLMTransport transport) { transport_ = transport; }
    bool hasTransport() const { return transport_ != nullptr; }
    /* Debug console: forget the throttle so the next scheduled request goes out now. */
    void forceNextRequest()
    {
        last_request_s_ = clock_s_ - 100000.0f;
        backoff_until_s_ = -1000.0f;
    }

    /* Upstream cadence: awake 30 min, asleep 45 min. The hard internal throttle
     * is 20 min normally and 10 min for forced events. */
    float intervalFor(bool sleeping) const { return sleeping ? 2700.0f : 1800.0f; }

    /* Reply from the transport: the assistant content JSON object, or nullptr
     * when the request failed. */
    bool applyTransportReply(const char *body);

private:
    ConsciousnessStateV3 latest_state_;
    LLMRequestBuffer request_buf_;
    LLMTransport transport_ = nullptr;
    bool in_flight_ = false;
    float in_flight_s_ = 0.0f;
    float clock_s_ = 0.0f;
    float last_request_s_ = -100000.0f;
    float backoff_until_s_ = -1000.0f;
    float last_req_stress_ = 0.1f;
    float last_req_curiosity_ = 0.5f;
    float last_req_comfort_ = 0.8f;
    float last_req_attachment_ = 0.2f;

    std::string buildPayload() const;
    void runLocalHeuristicFallback(float stress, float curiosity, float comfort, float attachment,
                                   const char *behavior, const char *events);
};
