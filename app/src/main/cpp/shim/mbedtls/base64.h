#pragma once
#include <cstddef>
#include <cstdint>

/* Tiny base64 encoder so the upstream screenshot helper still links. */
static inline int mbedtls_base64_encode(unsigned char *dst, size_t dlen, size_t *olen,
                                        const unsigned char *src, size_t slen)
{
    static const char tab[] =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    const size_t need = ((slen + 2) / 3) * 4;
    if (olen) *olen = need;
    if (!dst || dlen < need + 1) return -1;
    size_t o = 0;
    for (size_t i = 0; i < slen; i += 3) {
        const uint32_t a = src[i];
        const uint32_t b = (i + 1 < slen) ? src[i + 1] : 0;
        const uint32_t c = (i + 2 < slen) ? src[i + 2] : 0;
        const uint32_t v = (a << 16) | (b << 8) | c;
        dst[o++] = (unsigned char)tab[(v >> 18) & 63];
        dst[o++] = (unsigned char)tab[(v >> 12) & 63];
        dst[o++] = (unsigned char)tab[(v >> 6) & 63];
        dst[o++] = (unsigned char)tab[v & 63];
        if (i + 1 >= slen) dst[o - 2] = '=';
        if (i + 2 >= slen) dst[o - 1] = '=';
    }
    dst[o] = '\0';
    return 0;
}
