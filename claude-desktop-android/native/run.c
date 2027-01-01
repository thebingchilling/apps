// Commands Claude Code runs are started outside of it, whether it is in proot or not. Built three times from this file:
// - client, static: stands in for bash, git and rg inside proot. Hands its arguments, settings, folder and open files over.
// - run, the same but not static: for any command, outside proot. Called as "cda-run socket folder program arguments".
// - server (-DSERVER): started outside proot, runs the real program there and reports how it ended.
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <unistd.h>
#define SOCK "/run/cda-run.sock"
#define DIR_ "/opt/cda-direct"
#define FDS 32
struct head { uint32_t size, argc, envc, nfd; int32_t fd[FDS]; };
static int all(int fd, void *b, size_t n, int out) { char *p = b; while (n) { ssize_t r = out ? send(fd, p, n, MSG_NOSIGNAL) : read(fd, p, n); if (r < 0 && errno == EINTR) continue; if (r <= 0) return -1; p += r; n -= r; } return 0; }
static int where(struct sockaddr_un *a, const char *p) { memset(a, 0, sizeof *a); a->sun_family = AF_UNIX; strncpy(a->sun_path, p, sizeof a->sun_path - 1); return socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0); }
#ifndef SERVER
extern char **environ; static volatile int sock = -1;
static void pass(int s) { int e = errno; unsigned char c = s; send(sock, &c, 1, MSG_NOSIGNAL | MSG_DONTWAIT); errno = e; }
static int kept(const char *e) { return strncmp(e, "PROOT_", 6) && strncmp(e, "LD_LIBRARY_PATH=", 16) && strncmp(e, "CLAUDE_CODE_SHELL=", 18) && strncmp(e, "USE_BUILTIN_RIPGREP=", 20); }
int main(int argc, char **argv) {
  const char *name = strrchr(argv[0], '/'); name = name ? name + 1 : argv[0]; if (*name == '-') name++;
  const char *at = SOCK, *dir = 0; int out = argc > 4 && !strcmp(name, "cda-run");
  char real[4096]; if (out) { at = argv[1]; dir = argv[2]; snprintf(real, sizeof real, "%s", argv[3]); argv += 4; argc -= 4; } else snprintf(real, sizeof real, "/usr/bin/%s", name);
  // The real programs come back for whatever they start themselves.
  char *path = getenv("PATH"), *in = path; while (in && (in = strstr(in, DIR_ ":"))) if (in == path || in[-1] == ':') memmove(in, in + sizeof DIR_, strlen(in + sizeof DIR_) + 1); else in++;
  char *shell = getenv("SHELL"); if (shell && !strncmp(shell, DIR_ "/", sizeof DIR_)) setenv("SHELL", "/bin/bash", 1);
  struct sockaddr_un a; int s = where(&a, at); if (s < 0 || connect(s, (void *)&a, sizeof a)) goto here;
  char cwd[4096]; if (dir) snprintf(cwd, sizeof cwd, "%s", dir); else if (!getcwd(cwd, sizeof cwd)) goto here;
  struct head h = { .argc = argc }; size_t n = strlen(real) + strlen(cwd) + 2; for (int i = 0; i < argc; i++) n += strlen(argv[i]) + 1; for (char **e = environ; *e; e++) if (kept(*e)) { n += strlen(*e) + 1; h.envc++; }
  h.size = n; char *b = malloc(n), *p = b; if (!b) goto here;
  p = stpcpy(p, real) + 1; p = stpcpy(p, cwd) + 1; for (int i = 0; i < argc; i++) p = stpcpy(p, argv[i]) + 1; for (char **e = environ; *e; e++) if (kept(*e)) p = stpcpy(p, *e) + 1;
  int fds[FDS]; for (int i = 0; i < 256 && h.nfd < FDS; i++) if (i != s && fcntl(i, F_GETFD) >= 0) { fds[h.nfd] = i; h.fd[h.nfd++] = i; }
  if (!h.nfd) goto here;
  union { char b[CMSG_SPACE(sizeof fds)]; struct cmsghdr h; } c; memset(&c, 0, sizeof c); struct iovec v = { &h, sizeof h }; struct msghdr m = { .msg_iov = &v, .msg_iovlen = 1, .msg_control = c.b, .msg_controllen = sizeof c.b };
  c.h.cmsg_level = SOL_SOCKET; c.h.cmsg_type = SCM_RIGHTS; c.h.cmsg_len = CMSG_LEN(h.nfd * sizeof *fds); m.msg_controllen = CMSG_SPACE(h.nfd * sizeof *fds); memcpy(CMSG_DATA(&c.h), fds, h.nfd * sizeof *fds);
  sock = s; int sig[] = { SIGTERM, SIGINT, SIGHUP, SIGQUIT, SIGUSR1, SIGUSR2, SIGWINCH, SIGCONT };
  for (size_t i = 0; i < sizeof sig / sizeof *sig; i++) { struct sigaction x = { .sa_handler = pass }, was; sigaction(sig[i], 0, &was); if (was.sa_handler != SIG_IGN) sigaction(sig[i], &x, 0); }
  if (sendmsg(s, &m, MSG_NOSIGNAL) != sizeof h) goto here;
  if (all(s, b, n, 1)) return 126;
  free(b); int null = open("/dev/null", O_RDWR); for (uint32_t i = 0; i < h.nfd && null >= 0; i++) dup2(null, fds[i]); // or a reader of our output would wait for us
  int st; if (all(s, &st, sizeof st, 0)) return 137;
  if (WIFSIGNALED(st)) { signal(WTERMSIG(st), SIG_DFL); kill(getpid(), WTERMSIG(st)); return 128 + WTERMSIG(st); }
  return WEXITSTATUS(st);
here: execv(real, argv); perror(real); return 127; }
#else
static volatile int gone;
static void child(int s) { gone = 1; }
static void one(int s) {
  struct head h; int fds[FDS]; union { char b[CMSG_SPACE(sizeof fds)]; struct cmsghdr h; } c; struct iovec v = { &h, sizeof h }; struct msghdr m = { .msg_iov = &v, .msg_iovlen = 1, .msg_control = c.b, .msg_controllen = sizeof c.b };
  if (recvmsg(s, &m, MSG_CMSG_CLOEXEC | MSG_WAITALL) != sizeof h) return; struct cmsghdr *x = CMSG_FIRSTHDR(&m); if (!x || x->cmsg_type != SCM_RIGHTS || h.nfd > FDS || x->cmsg_len != CMSG_LEN(h.nfd * sizeof *fds)) return; memcpy(fds, CMSG_DATA(x), h.nfd * sizeof *fds);
  if (h.size > 16 << 20 || !h.argc || h.argc > h.size || h.envc > h.size) return; char *b = malloc(h.size + 1), *p = b, *end = b + h.size; if (!b || all(s, b, h.size, 0)) return; *end = 0;
  char *l[2], **argv = calloc(h.argc + 1, sizeof *argv), **env = calloc(h.envc + 1, sizeof *env); if (!argv || !env) return;
  for (uint32_t i = 0; i < 2 + h.argc + h.envc; i++) { if (p >= end) return; *(i < 2 ? &l[i] : i < 2 + h.argc ? &argv[i - 2] : &env[i - 2 - h.argc]) = p; p += strlen(p) + 1; }
  sigset_t block, was; sigemptyset(&block); sigaddset(&block, SIGCHLD); sigprocmask(SIG_BLOCK, &block, &was); struct sigaction ch = { .sa_handler = child }; sigaction(SIGCHLD, &ch, 0);
  pid_t pid = fork();
  if (!pid) { setsid(); signal(SIGCHLD, SIG_DFL); signal(SIGPIPE, SIG_DFL); sigprocmask(SIG_SETMASK, &was, 0); prctl(PR_SET_PDEATHSIG, 0); int null = open("/dev/null", O_RDWR | O_CLOEXEC); for (uint32_t i = 0; i < h.nfd; i++) fds[i] = fcntl(fds[i], F_DUPFD_CLOEXEC, 300); for (int i = 0; i < 3; i++) dup2(null, i); // out of the way of the numbers they need
    for (uint32_t i = 0; i < h.nfd; i++) dup2(fds[i], h.fd[i]); if (chdir(l[1])) { perror(l[1]); _exit(126); } execve(l[0], argv, env); perror(l[0]); _exit(127); }
  for (uint32_t i = 0; i < h.nfd; i++) close(fds[i]);
  free(b); if (pid < 0) return;
  for (int st, open_ = 1;;) {
    if (waitpid(pid, &st, WNOHANG) == pid) { all(s, &st, sizeof st, 1); return; }
    struct pollfd f = { open_ ? s : -1, POLLIN, 0 }; if (ppoll(&f, 1, 0, &was) <= 0) continue;
    unsigned char sig; ssize_t r = read(s, &sig, 1);
    if (r == 1) kill(-pid, sig); else if (!r || errno != EINTR) { open_ = 0; kill(-pid, SIGKILL); } } } // the stand-in was killed, so this goes too
int main(void) {
  prctl(PR_SET_PDEATHSIG, SIGKILL); struct sockaddr_un a; int s = where(&a, SOCK); unlink(SOCK); umask(077); if (s < 0 || bind(s, (void *)&a, sizeof a) || listen(s, 64)) { perror(SOCK); return 1; }
  umask(022); struct sigaction x = { .sa_handler = SIG_IGN, .sa_flags = SA_NOCLDWAIT }; sigaction(SIGCHLD, &x, 0); signal(SIGPIPE, SIG_IGN);
  for (;;) { int c = accept4(s, 0, 0, SOCK_CLOEXEC); if (c < 0) { if (errno == EINTR || errno == ECONNABORTED) continue; usleep(100000); continue; } if (!fork()) { close(s); one(c); _exit(0); } close(c); } }
#endif
