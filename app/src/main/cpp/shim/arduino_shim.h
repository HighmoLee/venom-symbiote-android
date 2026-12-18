/* Minimal Arduino compatibility layer for the Android NDK port.
 *
 * The upstream project is an Arduino sketch. The simulation modules only use
 * timing, logging, random helpers and a tiny String, all provided here without
 * pulling in any ESP-IDF or Arduino core.
 */
#pragma once

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <cctype>
#include <random>
#include <string>
#include <thread>

#include <android/log.h>

typedef uint8_t byte;

#ifndef PI
#define PI 3.14159265358979323846f
#endif

static inline uint64_t venom_steady_us()
{
    using namespace std::chrono;
    return (uint64_t)duration_cast<microseconds>(steady_clock::now().time_since_epoch()).count();
}

static inline uint32_t millis(void)
{
    return (uint32_t)(venom_steady_us() / 1000ULL);
}

static inline uint32_t micros(void)
{
    return (uint32_t)venom_steady_us();
}

static inline void delay(uint32_t ms)
{
    std::this_thread::sleep_for(std::chrono::milliseconds(ms));
}

static inline std::mt19937 &venom_rng()
{
    static std::mt19937 rng(0x5EED1234u);
    return rng;
}

static inline long random(long max)
{
    if (max <= 0) {
        return 0;
    }
    return (long)(venom_rng()() % (uint32_t)max);
}

static inline long random(long min, long max)
{
    if (max <= min) {
        return min;
    }
    return min + (long)(venom_rng()() % (uint32_t)(max - min));
}

static inline uint32_t esp_random(void)
{
    return venom_rng()();
}

template <typename T> static inline T constrain(T v, T lo, T hi)
{
    return v < lo ? lo : (v > hi ? hi : v);
}

template <typename T> static inline T map_value(T v, T in_min, T in_max, T out_min, T out_max)
{
    if (in_max == in_min) {
        return out_min;
    }
    return (T)((v - in_min) * (out_max - out_min) / (in_max - in_min) + out_min);
}

/* Upstream Serial chatter is optional; compile with -DVENOM_SERIAL_LOG=1 to
 * route it to logcat for debugging. Default is quiet (per-frame prints in the
 * SWING code path would otherwise flood logcat). */
#ifndef VENOM_SERIAL_LOG
#define VENOM_SERIAL_LOG 0
#endif

class SerialShim {
public:
    void begin(unsigned long) {}
    void printf(const char *fmt, ...)
    {
        if (!VENOM_SERIAL_LOG) {
            return;
        }
        va_list args;
        va_start(args, fmt);
        char line[512];
        vsnprintf(line, sizeof(line), fmt, args);
        va_end(args);
        size_t len = strlen(line);
        while (len && (line[len - 1] == '\n' || line[len - 1] == '\r')) {
            line[--len] = '\0';
        }
        __android_log_print(ANDROID_LOG_INFO, "venom", "%s", line);
    }
    void println(const char *s = "")
    {
        if (!VENOM_SERIAL_LOG) {
            return;
        }
        __android_log_print(ANDROID_LOG_INFO, "venom", "%s", s);
    }
    void print(const char *s = "")
    {
        if (!VENOM_SERIAL_LOG) {
            return;
        }
        __android_log_print(ANDROID_LOG_INFO, "venom", "%s", s);
    }
    void flush() {}
};

static SerialShim Serial;

/* Small String stand-in used by a few engine APIs (demo actions, names). */
class String {
public:
    String() {}
    String(const char *s) : value_(s ? s : "") {}
    String(const std::string &s) : value_(s) {}
    const char *c_str() const { return value_.c_str(); }
    size_t length() const { return value_.size(); }
    bool isEmpty() const { return value_.empty(); }
    String &operator=(const char *s)
    {
        value_ = s ? s : "";
        return *this;
    }
    bool operator==(const char *s) const { return value_ == (s ? s : ""); }
    bool operator==(const String &other) const { return value_ == other.value_; }
    bool operator!=(const String &other) const { return value_ != other.value_; }
    String &operator+=(const char *s)
    {
        value_ += s ? s : "";
        return *this;
    }
    String &operator+=(const String &other)
    {
        value_ += other.value_;
        return *this;
    }
    String operator+(const char *s) const { return String(value_ + (s ? s : "")); }
    char operator[](size_t i) const { return i < value_.size() ? value_[i] : '\0'; }
    void toLowerCase()
    {
        for (char &c : value_) {
            c = (char)tolower((unsigned char)c);
        }
    }
    void trim()
    {
        size_t b = value_.find_first_not_of(" \t\r\n");
        size_t e = value_.find_last_not_of(" \t\r\n");
        value_ = b == std::string::npos ? "" : value_.substr(b, e - b + 1);
    }
    int indexOf(char c) const
    {
        size_t p = value_.find(c);
        return p == std::string::npos ? -1 : (int)p;
    }
    int indexOf(const char *s) const
    {
        size_t p = value_.find(s ? s : "");
        return p == std::string::npos ? -1 : (int)p;
    }
    int lastIndexOf(char c) const
    {
        size_t p = value_.rfind(c);
        return p == std::string::npos ? -1 : (int)p;
    }
    String substring(int from) const
    {
        if (from < 0) from = 0;
        if ((size_t)from > value_.size()) return String();
        return String(value_.substr((size_t)from));
    }
    String substring(int from, int to) const
    {
        if (from < 0) from = 0;
        if (to < from) to = from;
        if ((size_t)from > value_.size()) return String();
        if ((size_t)to > value_.size()) to = (int)value_.size();
        return String(value_.substr((size_t)from, (size_t)(to - from)));
    }
    bool startsWith(const char *s) const
    {
        return value_.rfind(s ? s : "", 0) == 0;
    }
    bool startsWith(const String &s) const { return startsWith(s.c_str()); }
    bool equalsIgnoreCase(const char *s) const
    {
        if (!s) return value_.empty();
        if (value_.size() != strlen(s)) return false;
        for (size_t i = 0; i < value_.size(); ++i) {
            if (tolower((unsigned char)value_[i]) != tolower((unsigned char)s[i])) return false;
        }
        return true;
    }
    std::string str() const { return value_; }

private:
    std::string value_;
};
