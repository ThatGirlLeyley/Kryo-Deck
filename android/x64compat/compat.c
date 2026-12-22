/* Kryodeck x86_64 libc helpers for Box64 on Android.
 *
 * Box64 wraps the Android (bionic) libc, which has no dcgettext, random_r,
 * initstate_r or srandom_r. Ubuntu's libfontconfig.so.1 needs these symbols,
 * so Box64 cannot load it (build 122 Play log). This small library exports
 * them and Kryodeck preloads it with BOX64_LD_PRELOAD.
 *
 * It also exports getaddrinfo and freeaddrinfo. Bionic's struct addrinfo has
 * ai_canonname before ai_addr; glibc's has ai_addr before ai_canonname. Box64
 * hands glibc programs the bionic result, so x86_64 code reads ai_addr as the
 * canonname (NULL) and connect() fails with EFAULT (build 125 Play log). The
 * wrappers call the real (bionic) functions and copy the result into the glibc
 * layout, and translate the AI_* flags and EAI_* codes.
 *
 * Build on an x86_64 Ubuntu machine (no libc needed):
 *   gcc -shared -fPIC -O2 -fno-stack-protector -fno-asynchronous-unwind-tables \
 *       -nostdlib -Wl,-soname,libkryo-glibc-compat.so \
 *       -Wl,--version-script=version.map -o ../app/src/main/assets/x64libs/libkryo-glibc-compat.so compat.c -lc -ldl
 *
 * Kryodeck's own code, MIT license.
 */
#include <stddef.h>
#include <stdint.h>

#define EINVAL 22

/* ---- getaddrinfo layout conversion ---- */

/* glibc x86_64 struct addrinfo: ai_addr comes before ai_canonname. */
struct gai {
    int ai_flags;
    int ai_family;
    int ai_socktype;
    int ai_protocol;
    unsigned int ai_addrlen;
    void *ai_addr;
    char *ai_canonname;
    struct gai *ai_next;
};

/* Bionic (Android) struct addrinfo: ai_canonname comes before ai_addr. */
struct bai {
    int ai_flags;
    int ai_family;
    int ai_socktype;
    int ai_protocol;
    unsigned int ai_addrlen;
    char *ai_canonname;
    void *ai_addr;
    struct bai *ai_next;
};

extern void *malloc(size_t size);
extern void free(void *ptr);
/* Use the old GLIBC_2.2.5 dlsym from libdl.so.2: Box64's wrapped Android
 * libdl answers "dlsym", and every x86_64 program asks for that name. */
extern void *dlsym_old(void *handle, const char *name);
__asm__(".symver dlsym_old,dlsym@GLIBC_2.2.5");

#define RTLD_NEXT ((void *)-1L)

typedef int (*gai_fn)(const char *, const char *, const struct gai *, struct gai **);
typedef void (*fai_fn)(struct gai *);

static gai_fn real_getaddrinfo;
static fai_fn real_freeaddrinfo;

static void resolve_real(void)
{
    if (!real_getaddrinfo)
        real_getaddrinfo = (gai_fn)dlsym_old(RTLD_NEXT, "getaddrinfo");
    if (!real_freeaddrinfo)
        real_freeaddrinfo = (fai_fn)dlsym_old(RTLD_NEXT, "freeaddrinfo");
}

/* AI_* flag values differ between glibc (x86_64) and bionic. */
static int flags_to_bionic(int f)
{
    int r = 0;
    if (f & 0x0001) r |= 0x0001; /* AI_PASSIVE */
    if (f & 0x0002) r |= 0x0002; /* AI_CANONNAME */
    if (f & 0x0004) r |= 0x0004; /* AI_NUMERICHOST */
    if (f & 0x0400) r |= 0x0008; /* AI_NUMERICSERV */
    if (f & 0x0008) r |= 0x0800; /* AI_V4MAPPED */
    if (f & 0x0010) r |= 0x0100; /* AI_ALL */
    if (f & 0x0020) r |= 0x0400; /* AI_ADDRCONFIG */
    return r;
}

static int flags_to_glibc(int f)
{
    int r = 0;
    if (f & 0x0001) r |= 0x0001;
    if (f & 0x0002) r |= 0x0002;
    if (f & 0x0004) r |= 0x0004;
    if (f & 0x0008) r |= 0x0400;
    if (f & 0x0800) r |= 0x0008;
    if (f & 0x0100) r |= 0x0010;
    if (f & 0x0400) r |= 0x0020;
    return r;
}

/* EAI_* error codes: bionic uses positive values, glibc negative ones. */
static int eai_to_glibc(int rc)
{
    switch (rc) {
    case 0: return 0;
    case 1: return -9;  /* EAI_ADDRFAMILY */
    case 2: return -3;  /* EAI_AGAIN */
    case 3: return -1;  /* EAI_BADFLAGS */
    case 4: return -4;  /* EAI_FAIL */
    case 5: return -6;  /* EAI_FAMILY */
    case 6: return -10; /* EAI_MEMORY */
    case 7: return -5;  /* EAI_NODATA */
    case 8: return -2;  /* EAI_NONAME */
    case 9: return -8;  /* EAI_SERVICE */
    case 10: return -7; /* EAI_SOCKTYPE */
    case 11: return -11; /* EAI_SYSTEM */
    case 12: return -1; /* EAI_BADHINTS */
    case 14: return -12; /* EAI_OVERFLOW */
    default: return -2;
    }
}

/* Converted lists, so freeaddrinfo can find the original (bionic) list. */
#define MAP_MAX 128
static struct gai *map_conv[MAP_MAX];
static void *map_orig[MAP_MAX];
static volatile int map_lock;

static void lock_map(void)
{
    while (__atomic_exchange_n(&map_lock, 1, __ATOMIC_ACQUIRE)) { }
}

static void unlock_map(void)
{
    __atomic_store_n(&map_lock, 0, __ATOMIC_RELEASE);
}

int getaddrinfo(const char *node, const char *service, const struct gai *hints,
                struct gai **res)
{
    resolve_real();
    if (!res) return -11;
    *res = 0;
    if (!real_getaddrinfo) return -4;

    struct bai bh;
    const struct gai *hp = 0;
    if (hints) {
        bh.ai_flags = flags_to_bionic(hints->ai_flags);
        bh.ai_family = hints->ai_family;
        bh.ai_socktype = hints->ai_socktype;
        bh.ai_protocol = hints->ai_protocol;
        bh.ai_addrlen = 0;
        bh.ai_canonname = 0;
        bh.ai_addr = 0;
        bh.ai_next = 0;
        hp = (const struct gai *)&bh;
    }

    struct bai *head = 0;
    int rc = real_getaddrinfo(node, service, hp, (struct gai **)&head);
    if (rc != 0 || !head) {
        if (rc == 0) rc = 8; /* no result */
        return eai_to_glibc(rc);
    }

    int n = 0;
    for (struct bai *p = head; p; p = p->ai_next) n++;
    struct gai *conv = (struct gai *)malloc((size_t)n * sizeof(struct gai));
    if (!conv) {
        real_freeaddrinfo((struct gai *)head);
        return -10;
    }
    int i = 0;
    for (struct bai *p = head; p; p = p->ai_next, i++) {
        conv[i].ai_flags = flags_to_glibc(p->ai_flags);
        conv[i].ai_family = p->ai_family;
        conv[i].ai_socktype = p->ai_socktype;
        conv[i].ai_protocol = p->ai_protocol;
        conv[i].ai_addrlen = p->ai_addrlen;
        conv[i].ai_addr = p->ai_addr;
        conv[i].ai_canonname = p->ai_canonname;
        conv[i].ai_next = (i + 1 < n) ? &conv[i + 1] : 0;
    }

    lock_map();
    int slot = -1;
    for (int j = 0; j < MAP_MAX; j++) {
        if (!map_conv[j]) { slot = j; break; }
    }
    if (slot >= 0) {
        map_conv[slot] = conv;
        map_orig[slot] = head;
    }
    unlock_map();
    if (slot < 0) {
        free(conv);
        real_freeaddrinfo((struct gai *)head);
        return -10;
    }
    *res = conv;
    return 0;
}

void freeaddrinfo(struct gai *ptr)
{
    if (!ptr) return;
    resolve_real();
    void *orig = 0;
    lock_map();
    for (int j = 0; j < MAP_MAX; j++) {
        if (map_conv[j] == ptr) {
            orig = map_orig[j];
            map_conv[j] = 0;
            map_orig[j] = 0;
            break;
        }
    }
    unlock_map();
    if (orig) {
        free(ptr);
        if (real_freeaddrinfo) real_freeaddrinfo((struct gai *)orig);
    } else if (real_freeaddrinfo) {
        real_freeaddrinfo(ptr);
    }
}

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
