// MD5 (RFC 1321), all that OrcaSlicer's engine asks of OpenSSL. Our own, so the app does not carry OpenSSL 1.1.1, whose licence does not go with the AGPL.
#pragma once
#include <cmath>
#include <cstdint>
#include <cstring>
#define MD5_DIGEST_LENGTH 16
struct MD5_CTX { uint32_t s[4]; uint64_t n; unsigned char b[64]; };
inline void md5_block(uint32_t *s, const unsigned char *p) {
    static const int R[4][4] = {{7, 12, 17, 22}, {5, 9, 14, 20}, {4, 11, 16, 23}, {6, 10, 15, 21}};
    static const struct T { uint32_t k[64]; T() { for (int i = 0; i < 64; i++) k[i] = (uint32_t) (int64_t) std::floor(std::fabs(std::sin(i + 1.0)) * 4294967296.0); } } t;
    uint32_t w[16], a = s[0], b = s[1], c = s[2], d = s[3];
    for (int i = 0; i < 16; i++) w[i] = p[i * 4] | p[i * 4 + 1] << 8 | p[i * 4 + 2] << 16 | (uint32_t) p[i * 4 + 3] << 24;
    for (int i = 0; i < 64; i++) {
        int q = i / 16, g = q == 0 ? i : q == 1 ? (5 * i + 1) & 15 : q == 2 ? (3 * i + 5) & 15 : (7 * i) & 15, r = R[q][i & 3];
        uint32_t f = q == 0 ? (b & c) | (~b & d) : q == 1 ? (d & b) | (~d & c) : q == 2 ? b ^ c ^ d : c ^ (b | ~d);
        f += a + t.k[i] + w[g]; a = d; d = c; c = b; b += f << r | f >> (32 - r);
    }
    s[0] += a; s[1] += b; s[2] += c; s[3] += d;
}
inline int MD5_Init(MD5_CTX *c) { *c = {{0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476}, 0, {}}; return 1; }
inline int MD5_Update(MD5_CTX *c, const void *v, size_t n) {
    auto p = (const unsigned char *) v; size_t h = c->n & 63; c->n += n;
    if (h) { size_t k = n < 64 - h ? n : 64 - h; memcpy(c->b + h, p, k); p += k; n -= k; if (h + k < 64) return 1; md5_block(c->s, c->b); }
    for (; n >= 64; p += 64, n -= 64) md5_block(c->s, p);
    if (n) memcpy(c->b, p, n);
    return 1;
}
inline int MD5_Final(unsigned char *o, MD5_CTX *c) {
    uint64_t bits = c->n * 8; unsigned char z[72] = {0x80}, l[8]; for (int i = 0; i < 8; i++) l[i] = bits >> (8 * i);
    MD5_Update(c, z, 1 + ((119 - (c->n & 63)) & 63)); MD5_Update(c, l, 8);
    for (int i = 0; i < 16; i++) o[i] = c->s[i / 4] >> (8 * (i & 3));
    return 1;
}
