// Lets programs of the Ubuntu environment run straight on Android's kernel, without proot. Loaded into each of them by the
// relocated glibc (etc/ld.so.preload). Paths are translated here, inside the program, which costs next to nothing.
// What this cannot serve (static programs, Go, Bun, dpkg) is started through proot instead, one program at a time.
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <ftw.h>
#include <glob.h>
#include <limits.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <link.h>
#include <signal.h>
#include <spawn.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/auxv.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/statfs.h>
#include <sys/statvfs.h>
#include <sys/syscall.h>
#include <sys/time.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <sys/xattr.h>
#include <ucontext.h>
#include <unistd.h>
#include <utime.h>

#define FILES "/data/data/dev.deskcompat/files"
#define FILES2 "/data/user/0/dev.deskcompat/files"
#define ROOT FILES "/ubuntu"
#define G FILES "/g"
#if defined(__aarch64__)
#define TRIPLE "aarch64-linux-gnu"
#define LOADER "ld-linux-aarch64.so.1"
#define INTERP "/lib/" LOADER
#define MACHINE EM_AARCH64
#else
#define TRIPLE "x86_64-linux-gnu"
#define LOADER "ld-linux-x86-64.so.2"
#define INTERP "/lib64/" LOADER
#define MACHINE EM_X86_64
#endif
#define HELPER ROOT "/run/cda-run.sock"
#define LIBS G "/lib:" ROOT "/usr/local/lib:" ROOT "/usr/lib/" TRIPLE ":" ROOT "/usr/lib"
#define EXPORT __attribute__((visibility("default")))
#define BUF (PATH_MAX + 128)
#define NEXT(name) ({ static __typeof__(&name) f; if (!f) f = (__typeof__(&name))dlsym(RTLD_NEXT, #name); f; })

static long raw(long n, long a, long b, long c, long d, long e, long f) {
#if defined(__aarch64__)
  register long x8 __asm__("x8") = n, x0 __asm__("x0") = a, x1 __asm__("x1") = b, x2 __asm__("x2") = c, x3 __asm__("x3") = d, x4 __asm__("x4") = e, x5 __asm__("x5") = f;
  __asm__ volatile("svc 0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4), "r"(x5) : "memory", "cc"); long r = x0;
#else
  long r; register long r10 __asm__("r10") = d, r8 __asm__("r8") = e, r9 __asm__("r9") = f;
  __asm__ volatile("syscall" : "=a"(r) : "a"(n), "D"(a), "S"(b), "d"(c), "r"(r10), "r"(r8), "r"(r9) : "rcx", "r11", "memory");
#endif
  if (r < 0 && r > -4096) { errno = -r; return -1; } return r;
}
#define A6(a, b, c, d, e, f, ...) (long)(a), (long)(b), (long)(c), (long)(d), (long)(e), (long)(f)
#define SYS(n, ...) raw(SYS_##n, A6(__VA_ARGS__ __VA_OPT__(,) 0, 0, 0, 0, 0, 0))

// ---- paths
static struct { const char *in, *out; size_t ni, no; } binds[64];
static int nbinds;
static char table[8192], self[PATH_MAX];
static uid_t me; static gid_t mine;

static int under(const char *p, const char *dir, size_t n) { return !strncmp(p, dir, n) && (!p[n] || p[n] == '/'); }
#define UNDER(p, dir) under(p, dir, sizeof(dir) - 1)

// Keeps ".." from climbing out of the environment, as "/.." is "/" in a real root.
static const char *clamp(const char *p, char *b) {
  if (!strstr(p, "/..") || strlen(p) >= PATH_MAX) return p;
  int depth = 0, low = 0;
  for (const char *s = p; *s;) { while (*s == '/') s++; size_t n = strcspn(s, "/"); if (n == 2 && s[0] == '.' && s[1] == '.') { if (--depth < low) low = depth; } else if (n && !(n == 1 && *s == '.')) depth++; s += n; }
  if (low >= 0) return p;
  char *o = b;
  for (const char *s = p; *s;) { while (*s == '/') s++; size_t n = strcspn(s, "/"); if (n == 2 && s[0] == '.' && s[1] == '.') { while (o > b && *--o != '/'); } else if (n && !(n == 1 && *s == '.')) { *o++ = '/'; memcpy(o, s, n); o += n; } s += n; }
  if (o == b) *o++ = '/';
  *o = 0; return b;
}
static const char *to(const char *p, char *b) {
  // The headers promise the compiler p is never null, but Rust programs probe with null.
  __asm__("" : "+r"(p));
  if (!p || p[0] != '/') return p;
  while (p[1] == '/') p++;
  const char *given = p; char c[PATH_MAX]; p = clamp(p, c);
  for (int i = 0; i < nbinds; i++) if (under(p, binds[i].in, binds[i].ni)) { if (binds[i].no + strlen(p + binds[i].ni) >= BUF) return given; memcpy(b, binds[i].out, binds[i].no); strcpy(b + binds[i].no, p + binds[i].ni); return b; }
  if (UNDER(p, "/proc")) return strcmp(p, "/proc/self/exe") || !*self ? (p == c ? strcpy(b, p) : p) : strcpy(b, self);
  if (UNDER(p, "/dev")) {
    if (UNDER(p, "/dev/shm")) { strcpy(b, ROOT "/tmp"); return strncat(b, p + 8, PATH_MAX - 1); }
    if (UNDER(p, "/dev/fd")) { strcpy(b, "/proc/self/fd"); return strncat(b, p + 7, PATH_MAX - 1); }
    return p == c ? strcpy(b, p) : p;
  }
  if (UNDER(p, "/sys") || UNDER(p, "/data")) return p == c ? strcpy(b, p) : p;
  size_t n = strlen(p); if (n >= PATH_MAX) return given;
  memcpy(b, ROOT, sizeof(ROOT) - 1); memcpy(b + sizeof(ROOT) - 1, p, n + 1); return b;
}
static char *back(char *p) {
  if (!p || p[0] != '/') return p;
  const char *r = 0; size_t skip = 0;
  if (UNDER(p, ROOT)) skip = sizeof(ROOT) - 1; else if (UNDER(p, FILES2 "/ubuntu")) skip = sizeof(FILES2 "/ubuntu") - 1;
  if (skip) { if (!p[skip]) strcpy(p, "/"); else memmove(p, p + skip, strlen(p + skip) + 1); return p; }
  for (int i = 0; i < nbinds; i++) if (binds[i].in[1] == 'r' && under(p, binds[i].out, binds[i].no)) { r = binds[i].in; size_t n = strlen(p + binds[i].no); if (n + binds[i].ni < PATH_MAX) { memmove(p + binds[i].ni, p + binds[i].no, n + 1); memcpy(p, r, binds[i].ni); } return p; }
  return p;
}
static ssize_t rawlink(const char *p, char *b, size_t n) { return SYS(readlinkat, AT_FDCWD, p, b, n); }
static char *cwd(char *b) { long n = SYS(getcwd, b, PATH_MAX); return n < 0 ? 0 : back(b); }

// Follows links by hand, inside the environment: the kernel would look for a link to /usr/bin/x in Android's own root.
static int walk(const char *in, char *out, int leaf, int must) {
  char rest[PATH_MAX], link[PATH_MAX], b[BUF]; int hops = 0; size_t o = 0; struct stat s;
  if (strlen(in) >= sizeof rest) { errno = ENAMETOOLONG; return -1; }
  strcpy(rest, in); char *r = rest; out[0] = 0;
  while (*r) {
    while (*r == '/') r++;
    size_t n = strcspn(r, "/"); if (!n) break;
    char *next = r + n; int last = !next[strspn(next, "/")];
    if (n == 1 && *r == '.') { r = next; continue; }
    if (n == 2 && r[0] == '.' && r[1] == '.') { while (o && out[--o] != '/'); out[o] = 0; r = next; continue; }
    if (o + n + 2 > PATH_MAX) { errno = ENAMETOOLONG; return -1; }
    size_t was = o; out[o++] = '/'; memcpy(out + o, r, n); o += n; out[o] = 0;
    if (last && !leaf) break;
    const char *real = to(out, b); ssize_t l = UNDER(out, "/proc") ? -1 : rawlink(real, link, sizeof link - 1);
    if (l < 0) { if (must && SYS(newfstatat, AT_FDCWD, real, &s, AT_SYMLINK_NOFOLLOW)) return -1; if (must && !last && !S_ISDIR(s.st_mode) && !S_ISLNK(s.st_mode)) { errno = ENOTDIR; return -1; } r = next; continue; }
    if (++hops > 40) { errno = ELOOP; return -1; }
    link[l] = 0; l = strlen(back(link)); if (l + strlen(next) + 2 > sizeof rest) { errno = ENAMETOOLONG; return -1; }
    memmove(rest + l, next, strlen(next) + 1); memcpy(rest, link, l);
    r = rest; o = link[0] == '/' ? 0 : was; out[o] = 0;
  }
  if (!o) strcpy(out, "/");
  return 0;
}
// Only after the kernel found nothing: is a link that points into the environment in the way?
static const char *again(int fd, const char *p, const char *tried, char *b, int leaf) {
  int e = errno; if (e != ENOENT && e != EACCES && e != ENOTDIR && e != EROFS && e != EPERM) return 0;
  if (!p || !*p) return 0;
  char full[BUF], dir[BUF], out[BUF], l[2]; struct stat s;
  if (leaf && rawlink(tried, l, 1) > 0) goto links;
  { size_t n = strlen(tried); if (n >= sizeof dir) return errno = e, (const char *)0;
    memcpy(dir, tried, n + 1); char *c = strrchr(dir, '/'); if (!c || c == dir) return errno = e, (const char *)0;
    *c = 0; if (!SYS(newfstatat, fd, dir, &s, 0)) return errno = e, (const char *)0; }
links:
  if (p[0] == '/') { if (strlen(p) >= PATH_MAX) return errno = e, (const char *)0; strcpy(full, p); }
  else { if (fd == AT_FDCWD) { if (!cwd(full)) return errno = e, (const char *)0; } else { char f[40]; snprintf(f, sizeof f, "/proc/self/fd/%d", fd); ssize_t n = rawlink(f, full, PATH_MAX - 1); if (n < 0) return errno = e, (const char *)0; full[n] = 0; back(full); }
    size_t n = strlen(full); if (n + strlen(p) + 2 > PATH_MAX) return errno = e, (const char *)0; full[n] = '/'; strcpy(full + n + 1, p); }
  if (walk(full, out, leaf, 0)) return errno = e, (const char *)0;
  const char *r = to(out, b); if (r != b) strcpy(b, r);
  errno = e; return strcmp(b, tried) ? b : 0;
}
// Runs `call` with P set to the translated path, and once more if a link was in the way.
#define VIA(fd, path, leaf, call) ({ char _a[BUF], _b[BUF]; const char *P = to(path, _a); __typeof__(call) _r = call; \
  if (_r < 0 && (P = again(fd, path, P, _b, leaf))) _r = call; _r; })

// ---- files. "root" owns what this app owns, as under proot.
static void own(struct stat *s) { if (s->st_uid == me) s->st_uid = 0; if (s->st_gid == mine) s->st_gid = 0; }
static int at_stat(int fd, const char *p, struct stat *s, int f) { int r = VIA(fd, p, !(f & AT_SYMLINK_NOFOLLOW), SYS(newfstatat, fd, P, s, f)); if (!r) own(s); return r; }
static int at_open(int fd, const char *p, int f, mode_t m) { return VIA(fd, p, !(f & O_NOFOLLOW) && (f & (O_CREAT | O_EXCL)) != (O_CREAT | O_EXCL), (int)SYS(openat, fd, P, f, m)); }
#define MODE(f) mode_t m = 0; if ((f) & O_CREAT || ((f) & O_TMPFILE) == O_TMPFILE) { va_list v; va_start(v, f); m = va_arg(v, mode_t); va_end(v); }
EXPORT int open(const char *p, int f, ...) { MODE(f) return at_open(AT_FDCWD, p, f, m); }
EXPORT int open64(const char *p, int f, ...) { MODE(f) return at_open(AT_FDCWD, p, f, m); }
EXPORT int openat(int d, const char *p, int f, ...) { MODE(f) return at_open(d, p, f, m); }
EXPORT int openat64(int d, const char *p, int f, ...) { MODE(f) return at_open(d, p, f, m); }
EXPORT int __open_2(const char *p, int f) { return at_open(AT_FDCWD, p, f, 0); }
EXPORT int __open64_2(const char *p, int f) { return at_open(AT_FDCWD, p, f, 0); }
EXPORT int __openat_2(int d, const char *p, int f) { return at_open(d, p, f, 0); }
EXPORT int __openat64_2(int d, const char *p, int f) { return at_open(d, p, f, 0); }
EXPORT int creat(const char *p, mode_t m) { return at_open(AT_FDCWD, p, O_CREAT | O_WRONLY | O_TRUNC, m); }
EXPORT int creat64(const char *p, mode_t m) { return at_open(AT_FDCWD, p, O_CREAT | O_WRONLY | O_TRUNC, m); }
#define STAT(sfx, T) \
  EXPORT int stat##sfx(const char *p, struct T *s) { return at_stat(AT_FDCWD, p, (struct stat *)s, 0); } \
  EXPORT int lstat##sfx(const char *p, struct T *s) { return at_stat(AT_FDCWD, p, (struct stat *)s, AT_SYMLINK_NOFOLLOW); } \
  EXPORT int fstat##sfx(int fd, struct T *s) { int r = SYS(fstat, fd, s); if (!r) own((struct stat *)s); return r; } \
  EXPORT int fstatat##sfx(int d, const char *p, struct T *s, int f) { return at_stat(d, p, (struct stat *)s, f); } \
  EXPORT int __xstat##sfx(int v, const char *p, struct T *s) { return at_stat(AT_FDCWD, p, (struct stat *)s, 0); } \
  EXPORT int __lxstat##sfx(int v, const char *p, struct T *s) { return at_stat(AT_FDCWD, p, (struct stat *)s, AT_SYMLINK_NOFOLLOW); } \
  EXPORT int __fxstat##sfx(int v, int fd, struct T *s) { return fstat##sfx(fd, s); } \
  EXPORT int __fxstatat##sfx(int v, int d, const char *p, struct T *s, int f) { return at_stat(d, p, (struct stat *)s, f); }
STAT(, stat) STAT(64, stat64)
EXPORT int statx(int d, const char *restrict p, int f, unsigned m, struct statx *restrict s) { int r = VIA(d, p, !(f & AT_SYMLINK_NOFOLLOW), SYS(statx, d, P, f, m, s)); if (!r) { if (s->stx_uid == me) s->stx_uid = 0; if (s->stx_gid == mine) s->stx_gid = 0; } return r; }
EXPORT int faccessat(int d, const char *p, int m, int f) { if (f & AT_SYMLINK_NOFOLLOW) { struct stat s; return at_stat(d, p, &s, f & ~AT_EACCESS); } return VIA(d, p, 1, SYS(faccessat, d, P, m)); }
EXPORT int access(const char *p, int m) { return faccessat(AT_FDCWD, p, m, 0); }
EXPORT int eaccess(const char *p, int m) { return faccessat(AT_FDCWD, p, m, 0); }
EXPORT int euidaccess(const char *p, int m) { return faccessat(AT_FDCWD, p, m, 0); }
EXPORT ssize_t readlinkat(int d, const char *restrict p, char *restrict b, size_t n) {
  if (p && !strcmp(p, "/proc/self/exe") && *self) { char s[PATH_MAX]; size_t l = strlen(back(strcpy(s, self))); if (l > n) l = n; memcpy(b, s, l); return l; }
  char t[PATH_MAX]; ssize_t l = VIA(d, p, 0, SYS(readlinkat, d, P, t, sizeof t - 1)); if (l < 0) return l;
  t[l] = 0; l = strlen(back(t)); if ((size_t)l > n) l = n; memcpy(b, t, l); return l; }
EXPORT ssize_t readlink(const char *restrict p, char *restrict b, size_t n) { return readlinkat(AT_FDCWD, p, b, n); }
EXPORT ssize_t __readlink_chk(const char *p, char *b, size_t n, size_t c) { return readlinkat(AT_FDCWD, p, b, n); }
EXPORT ssize_t __readlinkat_chk(int d, const char *p, char *b, size_t n, size_t c) { return readlinkat(d, p, b, n); }
EXPORT char *realpath(const char *restrict p, char *restrict out) {
  char full[BUF], r[BUF]; if (!p) { errno = EINVAL; return 0; } if (!*p) { errno = ENOENT; return 0; }
  if (*p == '/') { if (strlen(p) >= PATH_MAX) { errno = ENAMETOOLONG; return 0; } strcpy(full, p); back(full); }
  else { if (!cwd(full)) return 0; size_t n = strlen(full); if (n + strlen(p) + 2 > PATH_MAX) { errno = ENAMETOOLONG; return 0; } full[n] = '/'; strcpy(full + n + 1, p); }
  if (!strcmp(full, "/proc/self/exe") && *self) strcpy(r, self); else if (UNDER(full, "/proc")) { char *x = NEXT(realpath)(full, r); if (!x) return 0; } else if (walk(full, r, 1, 1)) return 0;
  back(r); return out ? strcpy(out, r) : strdup(r); }
EXPORT char *__realpath_chk(const char *p, char *b, size_t n) { return realpath(p, b); }
EXPORT char *canonicalize_file_name(const char *p) { return realpath(p, 0); }
EXPORT char *getcwd(char *b, size_t n) { char t[PATH_MAX]; if (!cwd(t)) return 0; size_t l = strlen(t) + 1; if (!b) { b = malloc(n > l ? n : l); return b ? strcpy(b, t) : 0; } if (l > n) { errno = n ? ERANGE : EINVAL; return 0; } return strcpy(b, t); }
EXPORT char *__getcwd_chk(char *b, size_t n, size_t c) { return getcwd(b, n); }
EXPORT char *get_current_dir_name(void) { return getcwd(0, 0); }
EXPORT int chdir(const char *p) { return VIA(AT_FDCWD, p, 1, SYS(chdir, P)); }
EXPORT int mkdirat(int d, const char *p, mode_t m) { return VIA(d, p, 0, SYS(mkdirat, d, P, m)); }
EXPORT int mkdir(const char *p, mode_t m) { return mkdirat(AT_FDCWD, p, m); }
EXPORT int unlinkat(int d, const char *p, int f) { return VIA(d, p, 0, SYS(unlinkat, d, P, f)); }
EXPORT int unlink(const char *p) { return unlinkat(AT_FDCWD, p, 0); }
EXPORT int rmdir(const char *p) { return unlinkat(AT_FDCWD, p, AT_REMOVEDIR); }
EXPORT int remove(const char *p) { int r = unlink(p); return r && (errno == EISDIR || errno == EPERM) ? rmdir(p) : r; }
EXPORT int renameat2(int a, const char *p, int b, const char *q, unsigned f) {
  char t[BUF], u[BUF], v[BUF]; const char *x = to(p, t), *y = to(q, u);
#ifdef SYS_renameat
#define REN() (f ? SYS(renameat2, a, x, b, y, f) : SYS(renameat, a, x, b, y))
#else
#define REN() SYS(renameat2, a, x, b, y, f)
#endif
  int r = REN(); if (!r) return 0;
  const char *s = again(a, p, x, v, 0); char w[BUF]; const char *z = again(b, q, y, w, 0); if (!s && !z) return r;
  if (s) x = s; if (z) y = z; return REN(); }
EXPORT int renameat(int a, const char *p, int b, const char *q) { return renameat2(a, p, b, q, 0); }
EXPORT int rename(const char *p, const char *q) { return renameat2(AT_FDCWD, p, AT_FDCWD, q, 0); }
// Android refuses hard links. "Other file system" is the answer every program knows to copy after.
EXPORT int linkat(int a, const char *p, int b, const char *q, int f) { char t[BUF], u[BUF]; int r = SYS(linkat, a, to(p, t), b, to(q, u), f); if (r && (errno == EACCES || errno == EPERM)) errno = EXDEV; return r; }
EXPORT int link(const char *p, const char *q) { return linkat(AT_FDCWD, p, AT_FDCWD, q, 0); }
EXPORT int symlinkat(const char *to_, int d, const char *p) { return VIA(d, p, 0, SYS(symlinkat, to_, d, P)); }
EXPORT int symlink(const char *to_, const char *p) { return symlinkat(to_, AT_FDCWD, p); }
EXPORT int fchmodat(int d, const char *p, mode_t m, int f) { if (f & AT_SYMLINK_NOFOLLOW) { struct stat s; if (at_stat(d, p, &s, f)) return -1; if (S_ISLNK(s.st_mode)) { errno = EOPNOTSUPP; return -1; } } return VIA(d, p, 1, SYS(fchmodat, d, P, m)); }
EXPORT int chmod(const char *p, mode_t m) { return fchmodat(AT_FDCWD, p, m, 0); }
EXPORT int lchmod(const char *p, mode_t m) { return fchmodat(AT_FDCWD, p, m, AT_SYMLINK_NOFOLLOW); }
EXPORT int fchownat(int d, const char *p, uid_t u, gid_t g, int f) { struct stat s; return at_stat(d, p, &s, f); }
EXPORT int chown(const char *p, uid_t u, gid_t g) { return fchownat(AT_FDCWD, p, u, g, 0); }
EXPORT int lchown(const char *p, uid_t u, gid_t g) { return fchownat(AT_FDCWD, p, u, g, AT_SYMLINK_NOFOLLOW); }
EXPORT int fchown(int fd, uid_t u, gid_t g) { return fcntl(fd, F_GETFD) < 0 ? -1 : 0; }
EXPORT int utimensat(int d, const char *p, const struct timespec t[2], int f) { if (!p) return SYS(utimensat, d, 0, t, f); return VIA(d, p, !(f & AT_SYMLINK_NOFOLLOW), SYS(utimensat, d, P, t, f)); }
static int tv(int d, const char *p, const struct timeval *t, int f) { struct timespec s[2]; if (t) for (int i = 0; i < 2; i++) { s[i].tv_sec = t[i].tv_sec; s[i].tv_nsec = t[i].tv_usec * 1000; } return utimensat(d, p, t ? s : 0, f); }
EXPORT int utimes(const char *p, const struct timeval t[2]) { return tv(AT_FDCWD, p, t, 0); }
EXPORT int lutimes(const char *p, const struct timeval t[2]) { return tv(AT_FDCWD, p, t, AT_SYMLINK_NOFOLLOW); }
EXPORT int futimesat(int d, const char *p, const struct timeval t[2]) { return tv(d, p, t, 0); }
EXPORT int utime(const char *p, const struct utimbuf *t) { struct timespec s[2]; if (t) { s[0] = (struct timespec){ t->actime, 0 }; s[1] = (struct timespec){ t->modtime, 0 }; } return utimensat(AT_FDCWD, p, t ? s : 0, 0); }
EXPORT int truncate(const char *p, off_t n) { return VIA(AT_FDCWD, p, 1, SYS(truncate, P, n)); }
EXPORT int truncate64(const char *p, off64_t n) { return truncate(p, n); }
EXPORT int mknodat(int d, const char *p, mode_t m, dev_t v) { return VIA(d, p, 0, SYS(mknodat, d, P, m, v)); }
EXPORT int mknod(const char *p, mode_t m, dev_t v) { return mknodat(AT_FDCWD, p, m, v); }
EXPORT int mkfifo(const char *p, mode_t m) { return mknodat(AT_FDCWD, p, (m & ~S_IFMT) | S_IFIFO, 0); }
EXPORT int mkfifoat(int d, const char *p, mode_t m) { return mknodat(d, p, (m & ~S_IFMT) | S_IFIFO, 0); }
EXPORT int statfs(const char *p, struct statfs *s) { return VIA(AT_FDCWD, p, 1, SYS(statfs, P, s)); }
EXPORT int statfs64(const char *p, struct statfs64 *s) { return statfs(p, (struct statfs *)s); }
EXPORT int statvfs(const char *restrict p, struct statvfs *restrict s) { return VIA(AT_FDCWD, p, 1, NEXT(statvfs)(P, s)); }
EXPORT int statvfs64(const char *restrict p, struct statvfs64 *restrict s) { return VIA(AT_FDCWD, p, 1, NEXT(statvfs64)(P, s)); }
EXPORT long pathconf(const char *p, int n) { char b[BUF]; return NEXT(pathconf)(to(p, b), n); }
EXPORT int inotify_add_watch(int fd, const char *p, uint32_t m) { return VIA(AT_FDCWD, p, 1, SYS(inotify_add_watch, fd, P, m)); }
EXPORT ssize_t getxattr(const char *p, const char *n, void *v, size_t s) { return VIA(AT_FDCWD, p, 1, SYS(getxattr, P, n, v, s)); }
EXPORT ssize_t lgetxattr(const char *p, const char *n, void *v, size_t s) { return VIA(AT_FDCWD, p, 0, SYS(lgetxattr, P, n, v, s)); }
EXPORT int setxattr(const char *p, const char *n, const void *v, size_t s, int f) { return VIA(AT_FDCWD, p, 1, SYS(setxattr, P, n, v, s, f)); }
EXPORT int lsetxattr(const char *p, const char *n, const void *v, size_t s, int f) { return VIA(AT_FDCWD, p, 0, SYS(lsetxattr, P, n, v, s, f)); }
EXPORT ssize_t listxattr(const char *p, char *l, size_t s) { return VIA(AT_FDCWD, p, 1, SYS(listxattr, P, l, s)); }
EXPORT ssize_t llistxattr(const char *p, char *l, size_t s) { return VIA(AT_FDCWD, p, 0, SYS(llistxattr, P, l, s)); }
EXPORT int removexattr(const char *p, const char *n) { return VIA(AT_FDCWD, p, 1, SYS(removexattr, P, n)); }
EXPORT int lremovexattr(const char *p, const char *n) { return VIA(AT_FDCWD, p, 0, SYS(lremovexattr, P, n)); }

// Programs that pass the number themselves, Node among them.
static long named(long n, long a, long b, long c, long d, long e, long f) {
  switch (n) {
    case SYS_openat: return at_open(a, (char *)b, c, d);
    case SYS_newfstatat: return at_stat(a, (char *)b, (struct stat *)c, d);
    case SYS_fstat: return fstat(a, (struct stat *)b);
    case SYS_statx: return statx(a, (char *)b, c, d, (struct statx *)e);
    case SYS_faccessat: return faccessat(a, (char *)b, c, 0);
    case SYS_faccessat2: return faccessat(a, (char *)b, c, d);
    case SYS_readlinkat: return readlinkat(a, (char *)b, (char *)c, d);
    case SYS_mkdirat: return mkdirat(a, (char *)b, c);
    case SYS_mknodat: return mknodat(a, (char *)b, c, d);
    case SYS_unlinkat: return unlinkat(a, (char *)b, c);
    case SYS_renameat2: return renameat2(a, (char *)b, c, (char *)d, e);
    case SYS_renameat: return renameat(a, (char *)b, c, (char *)d);
    case SYS_linkat: return linkat(a, (char *)b, c, (char *)d, e);
    case SYS_symlinkat: return symlinkat((char *)a, b, (char *)c);
    case SYS_fchmodat: return fchmodat(a, (char *)b, c, 0);
    case SYS_fchownat: return fchownat(a, (char *)b, c, d, e);
    case SYS_fchown: return fchown(a, b, c);
    case SYS_utimensat: return utimensat(a, (char *)b, (struct timespec *)c, d);
    case SYS_chdir: return chdir((char *)a);
    case SYS_truncate: return truncate((char *)a, b);
    case SYS_statfs: return statfs((char *)a, (struct statfs *)b);
    case SYS_inotify_add_watch: return inotify_add_watch(a, (char *)b, c);
    case SYS_getcwd: { char t[PATH_MAX]; if (!cwd(t)) return -1; size_t l = strlen(t) + 1; if (l > (size_t)b) { errno = ERANGE; return -1; } memcpy((char *)a, t, l); return l; }
    case SYS_connect: return connect(a, (struct sockaddr *)b, c);
    case SYS_bind: return bind(a, (struct sockaddr *)b, c);
    case SYS_execve: return execve((char *)a, (char **)b, (char **)c);
    case SYS_getuid: case SYS_geteuid: case SYS_getgid: case SYS_getegid: return 0;
    case SYS_openat2: case SYS_fchmodat2: case SYS_close_range: case SYS_epoll_pwait2: errno = ENOSYS; return -1;
#if defined(__x86_64__)
    case SYS_open: return at_open(AT_FDCWD, (char *)a, b, c);
    case SYS_creat: return creat((char *)a, b);
    case SYS_stat: return stat((char *)a, (struct stat *)b);
    case SYS_lstat: return lstat((char *)a, (struct stat *)b);
    case SYS_access: return access((char *)a, b);
    case SYS_readlink: return readlink((char *)a, (char *)b, c);
    case SYS_mkdir: return mkdir((char *)a, b);
    case SYS_rmdir: return rmdir((char *)a);
    case SYS_unlink: return unlink((char *)a);
    case SYS_rename: return rename((char *)a, (char *)b);
    case SYS_link: return link((char *)a, (char *)b);
    case SYS_symlink: return symlink((char *)a, (char *)b);
    case SYS_chmod: return chmod((char *)a, b);
    case SYS_chown: return chown((char *)a, b, c);
    case SYS_lchown: return lchown((char *)a, b, c);
#endif
  }
  return raw(n, a, b, c, d, e, f); }
EXPORT long syscall(long n, ...) {
  va_list v; va_start(v, n); long a = va_arg(v, long), b = va_arg(v, long), c = va_arg(v, long), d = va_arg(v, long), e = va_arg(v, long), f = va_arg(v, long); va_end(v);
  return named(n, a, b, c, d, e, f); }

// ---- library calls that open files without going through the calls above
static int fmode(const char *m) { int f = strchr(m, '+') ? O_RDWR : *m == 'r' ? O_RDONLY : O_WRONLY; if (*m == 'w') f |= O_CREAT | O_TRUNC; if (*m == 'a') f |= O_CREAT | O_APPEND; for (m++; *m && *m != ','; m++) f |= *m == 'x' ? O_EXCL : *m == 'e' ? O_CLOEXEC : 0; return f; }
EXPORT FILE *fopen(const char *restrict p, const char *restrict m) { int fd = at_open(AT_FDCWD, p, fmode(m), 0666); if (fd < 0) return 0; FILE *f = fdopen(fd, m); if (!f) close(fd); return f; }
EXPORT FILE *fopen64(const char *restrict p, const char *restrict m) { return fopen(p, m); }
EXPORT FILE *freopen(const char *restrict p, const char *restrict m, FILE *restrict f) { char b[BUF]; return NEXT(freopen)(to(p, b), m, f); }
EXPORT FILE *freopen64(const char *restrict p, const char *restrict m, FILE *restrict f) { char b[BUF]; return NEXT(freopen64)(to(p, b), m, f); }
EXPORT DIR *opendir(const char *p) { int fd = at_open(AT_FDCWD, p, O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NONBLOCK, 0); if (fd < 0) return 0; DIR *d = fdopendir(fd); if (!d) close(fd); return d; }
#define SCAN(sfx, D) EXPORT int scandir##sfx(const char *restrict p, struct D ***restrict l, int (*f)(const struct D *), int (*c)(const struct D **, const struct D **)) { char b[BUF]; return NEXT(scandir##sfx)(to(p, b), l, f, c); }
SCAN(, dirent) SCAN(64, dirent64)
#define TEMP(name, args, call, tail) EXPORT int name args { char b[BUF]; char *p = (char *)to(t, b); int r = NEXT(name) call; if (p != t) { size_t k = 6 + (tail), n = strlen(t); if (n >= k) memcpy(t + n - k, p + strlen(p) - k, 6); } return r; }
TEMP(mkstemp, (char *t), (p), 0) TEMP(mkstemp64, (char *t), (p), 0) TEMP(mkostemp, (char *t, int f), (p, f), 0) TEMP(mkostemp64, (char *t, int f), (p, f), 0)
TEMP(mkstemps, (char *t, int s), (p, s), s) TEMP(mkstemps64, (char *t, int s), (p, s), s) TEMP(mkostemps, (char *t, int s, int f), (p, s, f), s) TEMP(mkostemps64, (char *t, int s, int f), (p, s, f), s)
EXPORT char *mkdtemp(char *t) { char b[BUF]; char *p = (char *)to(t, b); if (!NEXT(mkdtemp)(p)) return 0; if (p != t) memcpy(t + strlen(t) - 6, p + strlen(p) - 6, 6); return t; }
EXPORT char *mktemp(char *t) { char b[BUF]; char *p = (char *)to(t, b); NEXT(mktemp)(p); if (p != t) { if (*p) memcpy(t + strlen(t) - 6, p + strlen(p) - 6, 6); else *t = 0; } return t; }
EXPORT FILE *tmpfile(void) { char t[] = "/tmp/tmpfXXXXXX"; int fd = mkstemp(t); if (fd < 0) return 0; unlink(t); return fdopen(fd, "w+"); }
EXPORT FILE *tmpfile64(void) { return tmpfile(); }
#define GLOB(sfx, T, S, D) \
  static int glstat##sfx(const char *p, struct S *s) { return lstat##sfx(p, s); } static int gstat##sfx(const char *p, struct S *s) { return stat##sfx(p, s); } static void *gopen##sfx(const char *p) { return opendir(p); } \
  EXPORT int glob##sfx(const char *restrict p, int f, int (*e)(const char *, int), T *restrict g) { \
    if (f & GLOB_ALTDIRFUNC) return NEXT(glob##sfx)(p, f, e, g); \
    g->gl_closedir = (void (*)(void *))closedir; g->gl_readdir = (struct D *(*)(void *))readdir##sfx; g->gl_opendir = gopen##sfx; g->gl_lstat = glstat##sfx; g->gl_stat = gstat##sfx; \
    return NEXT(glob##sfx)(p, f | GLOB_ALTDIRFUNC, e, g); }
GLOB(, glob_t, stat, dirent) GLOB(64, glob64_t, stat64, dirent64)
static __thread __nftw_func_t walker; static __thread __ftw_func_t walker1;
static int nwalk(const char *p, const struct stat *s, int f, struct FTW *w) { char b[BUF]; strncpy(b, p, BUF - 1); b[BUF - 1] = 0; struct FTW x = *w; size_t n = strlen(b); back(b); x.base -= n - strlen(b); struct stat t = *s; own(&t); return walker(b, &t, f, &x); }
static int fwalk(const char *p, const struct stat *s, int f) { char b[BUF]; strncpy(b, p, BUF - 1); b[BUF - 1] = 0; struct stat t = *s; own(&t); return walker1(back(b), &t, f); }
EXPORT int nftw(const char *p, __nftw_func_t f, int n, int g) { char b[BUF]; __nftw_func_t was = walker; walker = f; int r = NEXT(nftw)(to(p, b), nwalk, n, g); walker = was; return r; }
EXPORT int nftw64(const char *p, __nftw64_func_t f, int n, int g) { return nftw(p, (__nftw_func_t)f, n, g); }
EXPORT int ftw(const char *p, __ftw_func_t f, int n) { char b[BUF]; __ftw_func_t was = walker1; walker1 = f; int r = NEXT(ftw)(to(p, b), fwalk, n); walker1 = was; return r; }
EXPORT int ftw64(const char *p, __ftw64_func_t f, int n) { return ftw(p, (__ftw_func_t)f, n); }
// The loader looks at who called, so these must end in a plain jump to the real one. gcc makes that jump at -O2.
static void *(*dlopen_)(const char *, int);
static __thread char lib[BUF];
EXPORT void *dlopen(const char *p, int f) { return dlopen_(p && *p == '/' ? to(p, lib) : p, f); }

// ---- sockets
static const struct sockaddr *sun(const struct sockaddr *a, socklen_t *n, struct sockaddr_un *u) {
  if (!a || a->sa_family != AF_UNIX || *n <= 2 || ((struct sockaddr_un *)a)->sun_path[0] != '/') return a;
  char p[sizeof u->sun_path + 1] = { 0 }, b[BUF]; size_t l = *n - 2; memcpy(p, ((struct sockaddr_un *)a)->sun_path, l < sizeof p - 1 ? l : sizeof p - 1);
  const char *r = to(p, b); if (strlen(r) >= sizeof u->sun_path) {
    // Too long for a socket address: go through a short path to its folder.
    static __thread int dir = -1; char *s = strrchr(b, '/'); if (r != b || !s) return a; *s = 0; if (dir >= 0) close(dir); dir = SYS(openat, AT_FDCWD, b, O_PATH | O_DIRECTORY | O_CLOEXEC, 0); if (dir < 0) return a;
    char t[BUF]; snprintf(t, sizeof t, "/proc/self/fd/%d/%s", dir, s + 1); if (strlen(t) >= sizeof u->sun_path) return a; strcpy(b, t); r = b; }
  u->sun_family = AF_UNIX; strcpy(u->sun_path, r); *n = offsetof(struct sockaddr_un, sun_path) + strlen(r) + 1; return (struct sockaddr *)u; }
EXPORT int connect(int fd, const struct sockaddr *a, socklen_t n) { struct sockaddr_un u; a = sun(a, &n, &u); return NEXT(connect)(fd, a, n); }
EXPORT int bind(int fd, const struct sockaddr *a, socklen_t n) { struct sockaddr_un u; a = sun(a, &n, &u); return NEXT(bind)(fd, a, n); }

// ---- who we are
static int bun; // this is Claude Code, with its own calls sent here
#define ZERO(t, n) EXPORT t n(void) { return 0; }
ZERO(uid_t, getuid) ZERO(uid_t, geteuid) ZERO(gid_t, getgid) ZERO(gid_t, getegid)
EXPORT int getresuid(uid_t *a, uid_t *b, uid_t *c) { *a = *b = *c = 0; return 0; }
EXPORT int getresgid(gid_t *a, gid_t *b, gid_t *c) { *a = *b = *c = 0; return 0; }
EXPORT int getgroups(int n, gid_t *l) { if (n > 0) *l = 0; return 1; }
EXPORT int setuid(uid_t u) { return 0; } EXPORT int seteuid(uid_t u) { return 0; } EXPORT int setgid(gid_t g) { return 0; } EXPORT int setegid(gid_t g) { return 0; }
EXPORT int setreuid(uid_t a, uid_t b) { return 0; } EXPORT int setregid(gid_t a, gid_t b) { return 0; } EXPORT int setresuid(uid_t a, uid_t b, uid_t c) { return 0; } EXPORT int setresgid(gid_t a, gid_t b, gid_t c) { return 0; }
EXPORT int setgroups(size_t n, const gid_t *l) { return 0; } EXPORT int initgroups(const char *u, gid_t g) { return 0; }

// ---- starting programs. Runs between fork and exec, so no malloc.
struct plan { const char *path; char *const *argv; char *const *envp; char exe[BUF + 8], real[BUF], script[PATH_MAX], line[256], cwd[PATH_MAX], proot[8192], path_[8192]; };
static int slurp(const char *p, char *b, size_t n) { int fd = SYS(openat, AT_FDCWD, p, O_RDONLY | O_CLOEXEC, 0); if (fd < 0) return -1; int r = read(fd, b, n); close(fd); return r; }
static int count(char *const *a) { int n = 0; if (a) while (a[n]) n++; return n; }
// 1: runs directly, 0: needs proot, 2: Claude Code, runs directly once runtime/trial.js has marked it, -1: not a program
static int kind(int fd, const char *h, ssize_t n, const char *path) {
  const Elf64_Ehdr *e = (void *)h; if (n < (ssize_t)sizeof *e || memcmp(h, ELFMAG, 4)) return -1;
  const char *base = strrchr(path, '/'); base = base ? base + 1 : path; if (!strncmp(base, "dpkg", 4) || !strncmp(base, "apt", 3)) return 0;
  if (e->e_ident[EI_CLASS] != ELFCLASS64 || e->e_machine != MACHINE || e->e_phoff + e->e_phnum * sizeof(Elf64_Phdr) > (size_t)n) return 0;
  const Elf64_Phdr *p = (void *)(h + e->e_phoff); int ok = 0;
  for (int i = 0; i < e->e_phnum; i++) { char b[600] = { 0 };
    if (p[i].p_type == PT_INTERP) { if (pread(fd, b, sizeof b - 1, p[i].p_offset) < 0) return 0; ok = !strcmp(b, INTERP); }
    if (p[i].p_type == PT_NOTE) { if (pread(fd, b, sizeof b - 1, p[i].p_offset) < 0) return 0; size_t l = p[i].p_filesz < sizeof b ? p[i].p_filesz : sizeof b; if (memmem(b, l, "Bun", 4)) return 2; if (memmem(b, l, "Go\0", 4)) return 0; } }
  return ok; }
// Room for what `ready` puts in front of the arguments.
#define EXTRA 72
static int proven(const struct stat *s, char *const envp[]) {
  for (char *const *v = envp; v && *v; v++) if (!strcmp(*v, "CDA_TRY=1")) return 1;
  char f[160]; snprintf(f, sizeof f, G "/ok/%lx-%lx-%lx", (long)s->st_ino, (long)s->st_size, (long)s->st_mtim.tv_sec); return !SYS(faccessat, AT_FDCWD, f, F_OK); }
static int helped(void) { struct sockaddr_un a = { .sun_family = AF_UNIX, .sun_path = HELPER }; int s = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0), r = s < 0 ? -1 : NEXT(connect)(s, (void *)&a, sizeof a); if (s >= 0) close(s); return !r; }
static int ready(struct plan *x, const char *path, char *const argv[], char *const envp[], char **out, char **env) {
  // Out here the stand-ins for use inside proot (run.c) would only lead back in.
  char plain[64]; if (!strncmp(path, "/opt/cda-direct/", 16) && strlen(path) < 48 && strcmp(path + 16, "server")) { strcpy(stpcpy(plain, "/usr/bin/"), path + 16); path = plain; }
  const char *p = path; char *const *rest = argv; char *lead[8]; int nl = 0, n = 0; char h[4096]; ssize_t got; int fd; struct stat s;
  for (int depth = 0;; depth++) {
    fd = at_open(AT_FDCWD, p, O_RDONLY | O_CLOEXEC, 0); if (fd < 0) return -1;
    if (faccessat(AT_FDCWD, p, X_OK, 0) || fstat(fd, &s) || !S_ISREG(s.st_mode)) { close(fd); errno = EACCES; return -1; }
    got = pread(fd, h, sizeof h, 0);
    if (got < 2 || h[0] != '#' || h[1] != '!') break;
    close(fd); if (depth > 3) { errno = ELOOP; return -1; }
    // Script: "#!program [one argument]". Only the outermost line has to survive, nested ones are not used in practice.
    if (depth) { errno = ENOEXEC; return -1; }
    size_t l = got - 2 < (ssize_t)sizeof x->line - 1 ? (size_t)got - 2 : sizeof x->line - 1; memcpy(x->line, h + 2, l); x->line[l] = 0; x->line[strcspn(x->line, "\n")] = 0;
    char *i = x->line + strspn(x->line, " \t"), *a = i + strcspn(i, " \t\r"); if (*a) *a++ = 0; a += strspn(a, " \t"); for (size_t k = strlen(a); k && strchr(" \t\r", a[k - 1]);) a[--k] = 0;
    if (!*i) { errno = ENOEXEC; return -1; }
    lead[nl++] = i; if (*a) lead[nl++] = a; lead[nl++] = (char *)path; if (*rest) rest++; p = i; }
  int k = kind(fd, h, got, p); 
  { char f[40]; snprintf(f, sizeof f, "/proc/self/fd/%d", fd); ssize_t l = rawlink(f, x->real, PATH_MAX - 1); close(fd); if (l < 0) return -1; x->real[l] = 0; }
  if (k < 0) { errno = ENOEXEC; return -1; }
  int own_ = k == 2 && proven(&s, envp);
  // The filter below would follow whatever Claude Code starts, so the helper outside starts it instead.
  if (bun && !own_ && helped()) { x->path = G "/lib/" LOADER; out[n++] = (char *)x->path; out[n++] = "--argv0"; out[n++] = "cda-run"; out[n++] = "--library-path"; out[n++] = G "/lib"; out[n++] = ROOT "/opt/cda-direct/run"; out[n++] = HELPER; out[n++] = cwd(x->cwd) ? x->cwd : "/"; out[n++] = strcpy(x->script, path); while (*argv) out[n++] = *argv++; out[n] = 0; x->argv = out; x->envp = envp; return 0; }
  if (k == 1 || own_) {
    x->path = G "/lib/" LOADER; out[n++] = (char *)x->path; out[n++] = "--argv0"; out[n++] = nl ? lead[0] : argv && argv[0] ? argv[0] : (char *)path; out[n++] = "--library-path"; out[n++] = LIBS; out[n++] = x->real;
    if (!nl && *rest) rest++;
    for (int i = nl ? 1 : 0; i < nl; i++) out[n++] = lead[i];
    while (rest && *rest) out[n++] = *rest++;
    out[n] = 0; x->argv = out; x->envp = env; n = 0;
    strcpy(x->exe, "CDA_EXE="); strcpy(x->exe + 8, x->real); env[n++] = x->exe; for (char *const *v = envp; v && *v; v++) if (strncmp(*v, "CDA_EXE=", 8) && strncmp(*v, "CDA_BUN=", 8)) env[n++] = *v;
    if (own_) env[n++] = "CDA_BUN=1";
    env[n] = 0; return 0; }
  // proot's own command line and settings, written by the app: words, an empty word, then NAME=value.
  int l = slurp(G "/etc/cda.proot", x->proot, sizeof x->proot - 1); if (l <= 0) return -1; x->proot[l] = 0;
  char *w = x->proot, *end = w + l; while (w < end && *w && n < EXTRA - 10) { out[n++] = w; w += strlen(w) + 1; } x->path = out[0];
  int ne = 0; for (w++; w < end && *w && ne < 8; w += strlen(w) + 1) env[ne++] = w;
  if (k == 2) { env[ne++] = "CLAUDE_CODE_SHELL=/opt/cda-direct/bash"; env[ne++] = "USE_BUILTIN_RIPGREP=0"; }
  for (char *const *v = envp; v && *v; v++) {
    if (!strncmp(*v, "LD_LIBRARY_PATH=", 16) || !strncmp(*v, "CDA_BUN=", 8) || (k == 2 && (!strncmp(*v, "CLAUDE_CODE_SHELL=", 18) || !strncmp(*v, "USE_BUILTIN_RIPGREP=", 20)))) continue;
    if (k == 2 && !strncmp(*v, "PATH=", 5) && strlen(*v) + 20 < sizeof x->path_) { strcpy(stpcpy(x->path_, "PATH=/opt/cda-direct:"), *v + 5); env[ne++] = x->path_; continue; }
    env[ne++] = *v; }
  env[ne] = 0; out[n++] = "-w"; out[n++] = cwd(x->cwd) ? x->cwd : "/";
  // A bare name would be looked up again, so say exactly which file.
  strcpy(x->script, x->real); out[n++] = back(x->script); if (!nl && *rest) rest++;
  for (int i = nl ? 1 : 0; i < nl; i++) out[n++] = lead[i];
  while (rest && *rest) out[n++] = *rest++;
  out[n] = 0; x->argv = out; x->envp = env; return 0; }
#define PLAN(path, argv, envp) struct plan x; char *_out[count(argv) + EXTRA], *_env[count(envp) + 14]; int bad = ready(&x, path, argv, envp, _out, _env)
EXPORT int execve(const char *p, char *const a[], char *const e[]) { if (p && (!strncmp(p, "/system/", 8) || !strncmp(p, "/data/app/", 10))) return SYS(execve, p, a, e); PLAN(p, a, e); return bad ? -1 : (int)SYS(execve, x.path, x.argv, x.envp); }
EXPORT int execv(const char *p, char *const a[]) { return execve(p, a, environ); }
EXPORT int fexecve(int fd, char *const a[], char *const e[]) { char f[40]; snprintf(f, sizeof f, "/proc/self/fd/%d", fd); return execve(f, a, e); }
static int found(const char *f, char *b) {
  if (strchr(f, '/')) { if (strlen(f) >= PATH_MAX) { errno = ENAMETOOLONG; return -1; } strcpy(b, f); return 0; }
  const char *p = getenv("PATH"); if (!p) p = "/usr/local/bin:/usr/bin:/bin"; int denied = 0; size_t l = strlen(f); if (!l) { errno = ENOENT; return -1; }
  for (;; p++) { size_t n = strcspn(p, ":"); if (n + l + 2 < PATH_MAX) { memcpy(b, p, n); if (n) b[n++] = '/'; strcpy(b + n, f); struct stat s; if (!stat(b, &s) && S_ISREG(s.st_mode)) { if (!access(b, X_OK)) return 0; denied = 1; } } p += strcspn(p, ":"); if (!*p) break; }
  errno = denied ? EACCES : ENOENT; return -1; }
EXPORT int execvpe(const char *f, char *const a[], char *const e[]) { char b[PATH_MAX]; if (found(f, b)) return -1; execve(b, a, e); if (errno != ENOEXEC) return -1;
  int n = count(a); char *v[n + 3]; v[0] = "sh"; v[1] = b; for (int i = 1; i <= n; i++) v[i + 1] = a[i]; if (!n) v[2] = 0; return execve("/bin/sh", v, e); }
EXPORT int execvp(const char *f, char *const a[]) { return execvpe(f, a, environ); }
#define LIST(first) va_list v; int n = 1; va_start(v, first); while (va_arg(v, char *)) n++; va_end(v); char *a[n + 1]; va_start(v, first); a[0] = (char *)first; for (int i = 1; i <= n; i++) a[i] = va_arg(v, char *);
EXPORT int execl(const char *p, const char *f, ...) { LIST(f) va_end(v); return execve(p, a, environ); }
EXPORT int execlp(const char *p, const char *f, ...) { LIST(f) va_end(v); return execvpe(p, a, environ); }
EXPORT int execle(const char *p, const char *f, ...) { LIST(f) char **e = va_arg(v, char **); va_end(v); return execve(p, a, e); }
EXPORT int posix_spawn(pid_t *restrict pid, const char *restrict p, const posix_spawn_file_actions_t *f, const posix_spawnattr_t *restrict t, char *const a[restrict], char *const e[restrict]) { PLAN(p, a, e); return bad ? errno : NEXT(posix_spawn)(pid, x.path, f, t, x.argv, x.envp); }
EXPORT int posix_spawnp(pid_t *restrict pid, const char *restrict p, const posix_spawn_file_actions_t *f, const posix_spawnattr_t *restrict t, char *const a[restrict], char *const e[restrict]) { char b[PATH_MAX]; if (found(p, b)) return errno; return posix_spawn(pid, b, f, t, a, e); }
EXPORT int posix_spawn_file_actions_addopen(posix_spawn_file_actions_t *restrict f, int fd, const char *restrict p, int o, mode_t m) { char b[BUF]; return NEXT(posix_spawn_file_actions_addopen)(f, fd, to(p, b), o, m); }
EXPORT int posix_spawn_file_actions_addchdir_np(posix_spawn_file_actions_t *restrict f, const char *restrict p) { char b[BUF]; return NEXT(posix_spawn_file_actions_addchdir_np)(f, to(p, b)); }
EXPORT int system(const char *c) {
  if (!c) return 1; char *a[] = { "sh", "-c", (char *)c, 0 }; pid_t pid; int st = -1; struct sigaction ign = { .sa_handler = SIG_IGN }, i, q; sigset_t block, was; posix_spawnattr_t t;
  sigaction(SIGINT, &ign, &i); sigaction(SIGQUIT, &ign, &q); sigemptyset(&block); sigaddset(&block, SIGCHLD); sigprocmask(SIG_BLOCK, &block, &was);
  sigset_t d; sigemptyset(&d); if (i.sa_handler != SIG_IGN) sigaddset(&d, SIGINT); if (q.sa_handler != SIG_IGN) sigaddset(&d, SIGQUIT);
  posix_spawnattr_init(&t); posix_spawnattr_setsigmask(&t, &was); posix_spawnattr_setsigdefault(&t, &d); posix_spawnattr_setflags(&t, POSIX_SPAWN_SETSIGDEF | POSIX_SPAWN_SETSIGMASK);
  int r = posix_spawn(&pid, "/bin/sh", 0, &t, a, environ); posix_spawnattr_destroy(&t);
  if (r) st = 127 << 8; else while (waitpid(pid, &st, 0) < 0 && errno == EINTR);
  sigaction(SIGINT, &i, 0); sigaction(SIGQUIT, &q, 0); sigprocmask(SIG_SETMASK, &was, 0); return st; }
static struct { FILE *f; pid_t pid; } pipes[64];
EXPORT FILE *popen(const char *c, const char *m) {
  int rd = !!strchr(m, 'r'), p[2], k = 0; char *a[] = { "sh", "-c", (char *)c, 0 }; while (k < 64 && pipes[k].f) k++; if (k == 64) { errno = EMFILE; return 0; }
  if (pipe2(p, O_CLOEXEC)) return 0; posix_spawn_file_actions_t f; posix_spawn_file_actions_init(&f); posix_spawn_file_actions_adddup2(&f, p[rd], rd);
  pid_t pid; int r = posix_spawn(&pid, "/bin/sh", &f, 0, a, environ); posix_spawn_file_actions_destroy(&f); close(p[rd]); if (r) { close(p[!rd]); errno = r; return 0; }
  if (!strchr(m, 'e')) fcntl(p[!rd], F_SETFD, 0); pipes[k].pid = pid; return pipes[k].f = fdopen(p[!rd], rd ? "r" : "w"); }
EXPORT int pclose(FILE *f) { for (int k = 0; k < 64; k++) if (pipes[k].f == f) { int st; pid_t pid = pipes[k].pid; pipes[k].f = 0; fclose(f); while (waitpid(pid, &st, 0) < 0) if (errno != EINTR) return -1; return st; } return NEXT(pclose)(f); }

// ---- system calls Android's filter kills a program for: answer "not available" instead, which programs handle.
#define OURS 0xcda
static void refused(int s, siginfo_t *i, void *c) {
  ucontext_t *u = c; int was = errno; long r = -ENOSYS;
#if defined(__aarch64__)
  unsigned long long *g = u->uc_mcontext.regs;
  if (i->si_errno == OURS) { r = named(g[8], g[0], g[1], g[2], g[3], g[4], g[5]); if (r == -1) r = -errno; }
  g[0] = r;
#else
  greg_t *g = u->uc_mcontext.gregs;
  if (i->si_errno == OURS) { r = named(g[REG_RAX], g[REG_RDI], g[REG_RSI], g[REG_RDX], g[REG_R10], g[REG_R8], g[REG_R9]); if (r == -1) r = -errno; }
  g[REG_RAX] = r;
#endif
  errno = was; }
// Nobody may turn this off: the kernel ends a program whose refused call finds no handler.
EXPORT int sigaction(int s, const struct sigaction *restrict a, struct sigaction *restrict o) { if (s == SIGSYS) { if (o) memset(o, 0, sizeof *o); return 0; } return NEXT(sigaction)(s, a, o); }
EXPORT int pthread_sigmask(int h, const sigset_t *restrict a, sigset_t *restrict o) { sigset_t t; if (a && h != SIG_UNBLOCK) { t = *a; sigdelset(&t, SIGSYS); a = &t; } return NEXT(pthread_sigmask)(h, a, o); }
EXPORT int sigprocmask(int h, const sigset_t *restrict a, sigset_t *restrict o) { sigset_t t; if (a && h != SIG_UNBLOCK) { t = *a; sigdelset(&t, SIGSYS); a = &t; } return NEXT(sigprocmask)(h, a, o); }

// ---- Claude Code's own calls: the kernel hands those with a path in them to `refused`, if made from the program's own code.
static int code(struct dl_phdr_info *i, size_t n, void *v) { unsigned long *r = v; for (int k = 0; k < i->dlpi_phnum; k++) { const ElfW(Phdr) *p = &i->dlpi_phdr[k]; if (p->p_type != PT_LOAD || !(p->p_flags & PF_X)) continue; unsigned long a = i->dlpi_addr + p->p_vaddr, b = a + p->p_memsz; if (a < r[0]) r[0] = a; if (b > r[1]) r[1] = b; } return 1; }
static const int ours[] = { SYS_openat, SYS_newfstatat, SYS_fstat, SYS_statx, SYS_faccessat, SYS_faccessat2, SYS_readlinkat, SYS_mkdirat, SYS_mknodat, SYS_unlinkat, SYS_renameat, SYS_renameat2, SYS_linkat, SYS_symlinkat, SYS_fchmodat, SYS_fchmodat2, SYS_fchownat, SYS_fchown,
  SYS_utimensat, SYS_chdir, SYS_truncate, SYS_statfs, SYS_inotify_add_watch, SYS_getcwd, SYS_connect, SYS_bind, SYS_execve, SYS_getuid, SYS_geteuid, SYS_getgid, SYS_getegid, SYS_openat2,
#if defined(__x86_64__)
  SYS_open, SYS_creat, SYS_stat, SYS_lstat, SYS_access, SYS_readlink, SYS_mkdir, SYS_rmdir, SYS_unlink, SYS_rename, SYS_link, SYS_symlink, SYS_chmod, SYS_chown, SYS_lchown,
#endif
};
static int catch_(void) {
  enum { N = sizeof ours / sizeof *ours }; unsigned long r[2] = { -1, 0 }; dl_iterate_phdr(code, r); if (r[0] >= r[1] || r[1] >> 32) return -1;
  struct sock_filter f[N + 9]; int n = 0;
#define ADD(...) f[n++] = (struct sock_filter)__VA_ARGS__
  ADD(BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)));
  for (int i = 0; i < N; i++) ADD(BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, ours[i], N - i, 0));
  ADD(BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW));
  ADD(BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, instruction_pointer) + 4)); ADD(BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0, 0, 3));
  ADD(BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, instruction_pointer))); ADD(BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, r[0], 0, 1)); ADD(BPF_JUMP(BPF_JMP | BPF_JGT | BPF_K, r[1], 0, 1));
  ADD(BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW)); ADD(BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP | OURS));
  struct sock_fprog p = { n, f }; return prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) || prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &p); }
__attribute__((constructor)) static void init(void) {
  me = SYS(getuid); mine = SYS(getgid); dlopen_ = (void *)dlsym(RTLD_NEXT, "dlopen");
  struct sigaction a = { .sa_sigaction = refused, .sa_flags = SA_SIGINFO | SA_NODEFER | SA_RESTART }; NEXT(sigaction)(SIGSYS, &a, 0);
  // One line per folder: path inside, tab, real path.
  int n = slurp(G "/etc/cda.map", table, sizeof table - 1);
  for (char *p = table; n > 0 && *p && nbinds < 64;) { char *t = strchr(p, '\t'), *e = strchr(p, '\n'); if (!t || !e || t > e) break; *t = *e = 0; binds[nbinds].in = p; binds[nbinds].ni = t - p; binds[nbinds].out = t + 1; binds[nbinds].no = e - t - 1; nbinds++; p = e + 1; }
  extern char *program_invocation_short_name; if (program_invocation_short_name) prctl(PR_SET_NAME, program_invocation_short_name);
  // The kernel thinks every program is the loader, so whoever starts one says which it is.
  char *exe = getenv("CDA_EXE"); if (exe && strlen(exe) < sizeof self) { strcpy(self, exe); unsetenv("CDA_EXE"); }
  if (getenv("CDA_BUN")) { unsetenv("CDA_BUN"); if (catch_()) { perror("direct: Claude Code cannot run this way here"); _exit(126); } bun = 1; }
}
