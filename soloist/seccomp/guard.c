/* LD_PRELOAD for Soloist on Android: keeps libsqaudit's SIGSYS handler in
 * place. Everything else about signals is Soloist's own. */
typedef void (*fn_sigaction)(void);
extern void *dlsym(void *, const char *);
extern int dprintf(int, const char *, ...);
#define RTLD_NEXT ((void *)-1l)
#define SIGSYS 31
#define EXPORT __attribute__((visibility("default")))
extern int unsetenv(const char *);

/* glibc's loader has read these by now and keeps what it took from them.
 * Left in the environment, they would reach whatever Soloist starts: Soloist
 * running itself again starts the launcher (its /proc/self/exe), and
 * Android's linker would then load glibc's libraries for it and fail
 * ("cannot find verneed/verdef ... _res"). The launcher puts them back for a
 * helper from their SQ_ copies. */
__attribute__((constructor)) static void forget_loader_environment(void) {
    unsetenv("LD_PRELOAD");
    unsetenv("LD_AUDIT");
    unsetenv("LD_LIBRARY_PATH");
}

static int (*real_sigaction)(int, const void *, void *);
EXPORT int sigaction(int sig, const void *act, void *old) {
    if (!real_sigaction) real_sigaction = (int (*)(int, const void *, void *))dlsym(RTLD_NEXT, "sigaction");
    if (sig == SIGSYS && act) {
        dprintf(2, "SQSECCOMP kept the SIGSYS handler\n");
        return real_sigaction(sig, (const void *)0, old);
    }
    return real_sigaction(sig, act, old);
}
EXPORT void *signal(int sig, void *handler) {
    if (sig == SIGSYS) return (void *)0;
    static void *(*real_signal)(int, void *);
    if (!real_signal) real_signal = (void *(*)(int, void *))dlsym(RTLD_NEXT, "signal");
    return real_signal(sig, handler);
}

/* A thread with SIGSYS blocked is killed by the kernel when the filter
 * refuses one of its calls, handler or not; so SIGSYS is never blocked. */
typedef struct { unsigned long w[16]; } sigset128;
static const sigset128 *unblock_sys(const sigset128 *set, sigset128 *copy) {
    if (!set) return set;
    *copy = *set;
    copy->w[0] &= ~(1ul << (SIGSYS - 1));
    return copy;
}
EXPORT int sigprocmask(int how, const void *set, void *old) {
    static int (*real)(int, const void *, void *);
    if (!real) real = (int (*)(int, const void *, void *))dlsym(RTLD_NEXT, "sigprocmask");
    sigset128 c;
    return real(how, how == 2 /* SIG_SETMASK */ || how == 0 /* SIG_BLOCK */ ? unblock_sys(set, &c) : set, old);
}
EXPORT int pthread_sigmask(int how, const void *set, void *old) {
    static int (*real)(int, const void *, void *);
    if (!real) real = (int (*)(int, const void *, void *))dlsym(RTLD_NEXT, "pthread_sigmask");
    sigset128 c;
    return real(how, how == 2 || how == 0 ? unblock_sys(set, &c) : set, old);
}

/* SQ_BLOCK_HOSTS: comma-separated parts of host names that do not resolve.
 * The recording Soloists of the offline downloads set it to "dealer": without
 * Spotify's dealer connection a Soloist never registers with Spotify Connect,
 * so a download neither shows up as playback on the account's devices nor
 * takes the active device from the user's own player. */
struct addrinfo;
extern char *getenv(const char *);
extern char *strstr(const char *, const char *);
#define EAI_NONAME (-2)

static int blocked_host(const char *node) {
    const char *list = getenv("SQ_BLOCK_HOSTS");
    if (!list || !*list || !node) return 0;
    char part[64];
    while (*list) {
        unsigned long n = 0;
        while (list[n] && list[n] != ',') n++;
        if (n > 0 && n < sizeof part) {
            for (unsigned long i = 0; i < n; i++) part[i] = list[i];
            part[n] = 0;
            if (strstr(node, part)) return 1;
        }
        list += n;
        if (*list == ',') list++;
    }
    return 0;
}

EXPORT int getaddrinfo(const char *node, const char *service, const struct addrinfo *hints, struct addrinfo **res) {
    static int (*real)(const char *, const char *, const struct addrinfo *, struct addrinfo **);
    if (!real) real = (int (*)(const char *, const char *, const struct addrinfo *, struct addrinfo **))dlsym(RTLD_NEXT, "getaddrinfo");
    if (blocked_host(node)) return EAI_NONAME;
    return real(node, service, hints, res);
}
