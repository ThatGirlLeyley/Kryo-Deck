/* Kryodeck x86_64 libc helpers for Box64 on Android.
 *
 * Box64 wraps the Android (bionic) libc, which has no dcgettext, random_r,
 * initstate_r or srandom_r. Ubuntu's libfontconfig.so.1 needs these symbols,
 * so Box64 cannot load it (build 122 Play log). This small library exports
 * them and Kryodeck preloads it with BOX64_LD_PRELOAD.
 *
 * Build on an x86_64 Ubuntu machine (no libc needed):
 *   gcc -shared -fPIC -O2 -fno-stack-protector -fno-asynchronous-unwind-tables \
 *       -nostdlib -Wl,-soname,libkryo-glibc-compat.so \
 *       -Wl,--version-script=version.map -o ../app/src/main/assets/x64libs/libkryo-glibc-compat.so compat.c
 *
 * Kryodeck's own code, MIT license.
 */
#include <stddef.h>
#include <stdint.h>

#define EINVAL 22

/* Same layout as glibc's struct random_data (x86_64). */
struct random_data {
    int32_t *fptr;
    int32_t *rptr;
    int32_t *state;
    int rand_type;
    int rand_deg;
    int rand_sep;
    int32_t *end_ptr;
};

int initstate_r(unsigned int seed, char *statebuf, size_t statelen,
                struct random_data *buf)
{
    if (!statebuf || !buf || statelen < 8) return -EINVAL;
    buf->state = (int32_t *)statebuf;
    buf->fptr = (int32_t *)statebuf;
    buf->rptr = (int32_t *)statebuf;
    buf->rand_type = 0;
    buf->rand_deg = 1;
    buf->rand_sep = 1;
    buf->end_ptr = (int32_t *)statebuf + 1;
    buf->state[0] = (int32_t)seed;
    return 0;
}

int random_r(struct random_data *buf, int32_t *result)
{
    if (!buf || !result || !buf->state) return EINVAL;
    /* Simple 31-bit linear congruential step, enough for fontconfig's use. */
    buf->state[0] = (int32_t)((uint32_t)buf->state[0] * 1103515245u + 12345u) & 0x7fffffff;
    *result = buf->state[0];
    return 0;
}

int srandom_r(unsigned int seed, struct random_data *buf)
{
    if (!buf || !buf->state) return EINVAL;
    buf->state[0] = (int32_t)seed;
    return 0;
}

/* No message catalogs: return the English text (the caller's buffer). */
char *dcgettext(const char *domain, const char *msgid, int category)
{
    (void)domain;
    (void)category;
    return (char *)msgid;
}

char *dgettext(const char *domain, const char *msgid)
{
    (void)domain;
    return (char *)msgid;
}

char *gettext(const char *msgid)
{
    return (char *)msgid;
}

char *dcngettext(const char *domain, const char *msgid1, const char *msgid2,
                 unsigned long n, int category)
{
    (void)domain;
    (void)category;
    return (char *)(n == 1 ? msgid1 : msgid2);
}

char *dngettext(const char *domain, const char *msgid1, const char *msgid2,
                unsigned long n)
{
    (void)domain;
    return (char *)(n == 1 ? msgid1 : msgid2);
}

char *ngettext(const char *msgid1, const char *msgid2, unsigned long n)
{
    return (char *)(n == 1 ? msgid1 : msgid2);
}
