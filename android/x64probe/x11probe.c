/*
 * Temporary X11 probe for Frost, Kryodeck's own code (MIT).
 *
 * Play runs this tiny x86_64 program with Box64 before Wine, with the same
 * environment as Wine. It shows what the X11 client libraries see inside
 * Box64: the DISPLAY value, a loopback TCP connect to a closed port, and
 * XOpenDisplay with and without the DISPLAY variable. Remove it when the X11
 * display works.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <netdb.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

static void probe_connect(const char *port)
{
    struct addrinfo hints, *res = NULL;
    memset(&hints, 0, sizeof hints);
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;
    errno = 0;
    int rc = getaddrinfo("127.0.0.1", port, &hints, &res);
    printf("X11PROBE getaddrinfo(127.0.0.1:%s) rc=%d %s\n", port, rc, rc ? gai_strerror(rc) : "ok");
    if (rc || !res) return;
    errno = 0;
    int fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    printf("X11PROBE socket fd=%d errno=%d\n", fd, errno);
    if (fd >= 0) {
        errno = 0;
        int cr = connect(fd, res->ai_addr, res->ai_addrlen);
        printf("X11PROBE connect(127.0.0.1:%s) rc=%d errno=%d\n", port, cr, errno);
        close(fd);
    }
    freeaddrinfo(res);
}

int main(void)
{
    const char *d = getenv("DISPLAY");
    printf("X11PROBE DISPLAY=[%s]\n", d ? d : "(null)");
    fflush(stdout);
    /* Closed port 1: ECONNREFUSED (111) shows that loopback TCP works. */
    probe_connect("1");
    fflush(stdout);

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
