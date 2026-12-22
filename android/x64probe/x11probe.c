/*
 * Temporary X11 probe for Frost, Kryodeck's own code (MIT).
 *
 * Play runs this tiny x86_64 program with Box64 before Wine, with the same
 * environment as Wine. Build 124 showed that connect() to 127.0.0.1 fails
 * with errno 14 (EFAULT) inside Box64. This version tests:
 *   - connect with a sockaddr on the stack (libc call and raw syscall),
 *   - connect with the sockaddr from getaddrinfo,
 *   - connect to the real X11 port 6000,
 *   - an abstract Unix socket connect (AF_UNIX),
 *   - XOpenDisplay(NULL) and XOpenDisplay("127.0.0.1:0").
 * Remove it when the X11 display works.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <netdb.h>
#include <netinet/in.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

/* Raw x86_64 syscall instruction, to bypass glibc's connect wrapper. */
static long raw_connect(int fd, const struct sockaddr *sa, socklen_t len)
{
    long ret;
    register long r10 __asm__("r10") = 0;
    (void)r10;
    __asm__ volatile("syscall"
                     : "=a"(ret)
                     : "a"(42L), "D"((long)fd), "S"((long)sa), "d"((long)len)
                     : "rcx", "r11", "memory");
    return ret;
}

static void show_sa(const char *tag, const struct sockaddr *sa, socklen_t len)
{
    printf("X11PROBE %s sa=%p len=%u bytes=", tag, (const void *)sa, (unsigned)len);
    if (sa) {
        const unsigned char *p = (const unsigned char *)sa;
        for (int i = 0; i < len && i < 8; i++) printf("%02x", p[i]);
    } else {
        printf("(null)");
    }
    printf("\n");
    fflush(stdout);
}

static void test_tcp(unsigned short port_be, const char *label)
{
    struct sockaddr_in sa;
    memset(&sa, 0, sizeof sa);
    sa.sin_family = AF_INET;
    sa.sin_port = port_be;
    sa.sin_addr.s_addr = 0x0100007f; /* 127.0.0.1 */
    const socklen_t len = sizeof sa;
    show_sa(label, (const struct sockaddr *)&sa, len);

    errno = 0;
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    int se = errno;
    printf("X11PROBE %s socket fd=%d errno=%d\n", label, fd, se);
    if (fd >= 0) {
        errno = 0;
        int cr = connect(fd, (const struct sockaddr *)&sa, len);
        printf("X11PROBE %s libc connect rc=%d errno=%d\n", label, cr, errno);
        close(fd);
    }

    fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd >= 0) {
        errno = 0;
        long rr = raw_connect(fd, (const struct sockaddr *)&sa, len);
        printf("X11PROBE %s raw connect ret=%ld errno=%d\n", label, rr, errno);
        close(fd);
    }
    fflush(stdout);
}

static void test_getaddrinfo(const char *port)
{
    struct addrinfo hints, *res = NULL;
    memset(&hints, 0, sizeof hints);
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;
    errno = 0;
    int rc = getaddrinfo("127.0.0.1", port, &hints, &res);
    printf("X11PROBE getaddrinfo(127.0.0.1:%s) rc=%d %s\n", port, rc, rc ? gai_strerror(rc) : "ok");
    if (rc || !res) { fflush(stdout); return; }
    printf("X11PROBE getaddrinfo family=%d socktype=%d proto=%d addrlen=%u addr=%p\n",
           res->ai_family, res->ai_socktype, res->ai_protocol,
           (unsigned)res->ai_addrlen, (const void *)res->ai_addr);
    show_sa("getaddrinfo", res->ai_addr, res->ai_addrlen);
    errno = 0;
    int fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    printf("X11PROBE getaddrinfo socket fd=%d errno=%d\n", fd, errno);
    if (fd >= 0) {
        errno = 0;
        int cr = connect(fd, res->ai_addr, res->ai_addrlen);
        printf("X11PROBE getaddrinfo libc connect rc=%d errno=%d\n", cr, errno);
        close(fd);
    }
    fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd >= 0) {
        errno = 0;
        long rr = raw_connect(fd, res->ai_addr, res->ai_addrlen);
        printf("X11PROBE getaddrinfo raw connect ret=%ld errno=%d\n", rr, errno);
        close(fd);
    }
    freeaddrinfo(res);
    fflush(stdout);
}

static void test_unix(void)
{
    const char *name = "kryo-x11-probe";
    struct sockaddr_un sa;
    memset(&sa, 0, sizeof sa);
    sa.sun_family = AF_UNIX;
    sa.sun_path[0] = 0; /* abstract socket */
    memcpy(sa.sun_path + 1, name, strlen(name));
    socklen_t len = (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1 + strlen(name));

    int srv = socket(AF_UNIX, SOCK_STREAM, 0);
    int be = errno;
    printf("X11PROBE unix socket srv=%d errno=%d\n", srv, be);
    if (srv < 0) { fflush(stdout); return; }
    errno = 0;
    int br = bind(srv, (const struct sockaddr *)&sa, len);
    printf("X11PROBE unix bind rc=%d errno=%d\n", br, errno);
    if (br == 0) {
        errno = 0;
        int lr = listen(srv, 2);
        printf("X11PROBE unix listen rc=%d errno=%d\n", lr, errno);
        int fd = socket(AF_UNIX, SOCK_STREAM, 0);
        if (fd >= 0) {
            errno = 0;
            int cr = connect(fd, (const struct sockaddr *)&sa, len);
            printf("X11PROBE unix libc connect rc=%d errno=%d\n", cr, errno);
            close(fd);
        }
        fd = socket(AF_UNIX, SOCK_STREAM, 0);
        if (fd >= 0) {
            errno = 0;
            long rr = raw_connect(fd, (const struct sockaddr *)&sa, len);
            printf("X11PROBE unix raw connect ret=%ld errno=%d\n", rr, errno);
            close(fd);
        }
    }
    close(srv);
    fflush(stdout);
}

int main(void)
{
    const char *d = getenv("DISPLAY");
    printf("X11PROBE DISPLAY=[%s]\n", d ? d : "(null)");
    fflush(stdout);

    test_tcp(0x0100, "stack:1");     /* port 1, closed: 111 = ECONNREFUSED */
    test_getaddrinfo("1");
    test_tcp(0x7017, "stack:6000"); /* port 6000, our X11 server */
    test_unix();

    void *h = dlopen("libX11.so.6", RTLD_NOW | RTLD_GLOBAL);
    if (!h) {
        const char *e = dlerror();
        printf("X11PROBE dlopen libX11 failed: %s\n", e ? e : "(no error)");
        return 0;
    }
    printf("X11PROBE libX11 opened\n");
    int (*xinit)(void) = (int (*)(void))dlsym(h, "XInitThreads");
    void *(*xopen)(const char *) = (void *(*)(const char *))dlsym(h, "XOpenDisplay");
    void (*xclose)(void *) = (void (*)(void *))dlsym(h, "XCloseDisplay");
    if (xinit) printf("X11PROBE XInitThreads=%d\n", xinit());
    fflush(stdout);
    if (!xopen) {
        printf("X11PROBE XOpenDisplay is missing\n");
        return 0;
    }
    errno = 0;
    void *dd = xopen(NULL);
    printf("X11PROBE XOpenDisplay(NULL)=%p errno=%d\n", dd, errno);
    fflush(stdout);
    if (dd && xclose) xclose(dd);
    errno = 0;
    void *dd2 = xopen("127.0.0.1:0");
    printf("X11PROBE XOpenDisplay(\"127.0.0.1:0\")=%p errno=%d\n", dd2, errno);
    fflush(stdout);
    if (dd2 && xclose) xclose(dd2);
    return 0;
}
