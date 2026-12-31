// Runs a program the way Android would: no Linux folders, an app's user id, and Android's refusals. usage: cage <root with /data> <uid> program...
#define _GNU_SOURCE
#include <errno.h>
#include <grp.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <unistd.h>
#define NO(n) BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, SYS_##n, 0, 1), BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP)
// proot answers these itself on a phone. The one in Ubuntu cannot, so tests of it build with -DLOOSE.
#ifdef LOOSE
#define CORE
#else
#define CORE NO(set_robust_list), NO(rseq), NO(clone3), NO(faccessat2), NO(epoll_pwait2), NO(openat2), NO(close_range),
#endif
#define DENY(n) BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, SYS_##n, 0, 1), BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | EACCES)
int main(int c, char **v) {
  int u = atoi(v[2]); if (chroot(v[1]) || chdir("/") || setgroups(0, 0) || setgid(u) || setuid(u)) { perror("cage"); return 1; }
  struct sock_filter f[] = { BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
    CORE NO(io_uring_setup), NO(landlock_create_ruleset), NO(futex_waitv), NO(chroot), NO(mount), NO(setuid), NO(setgid), NO(setresuid), NO(setresgid), NO(setgroups), NO(sethostname), NO(syslog), NO(shmget), NO(shmat), NO(semget), NO(msgget), NO(mq_open), NO(add_key), NO(keyctl), NO(swapon), NO(init_module), NO(settimeofday),
#ifdef SYS_link
    DENY(link),
#endif
    DENY(linkat), BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW) };
  struct sock_fprog p = { sizeof f / sizeof *f, f }; if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) || prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &p)) { perror("seccomp"); return 1; }
  execv(v[3], v + 3); perror(v[3]); return 127; }
