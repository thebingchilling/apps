# Checks direct mode against real programs. Runs inside the environment, started directly: see cage.c.
cd /root/projects; rm -rf t; mkdir t; cd t
ck() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: got [$2] want [$3]"; fi; }
ck exe "$(readlink /proc/self/exe)" /usr/bin/readlink
ck node-exe "$(node -p process.execPath)" /opt/node/bin/node
ck perl "$(perl -e 'print $^X')" /usr/bin/perl
ck alt "$(realpath /usr/bin/awk)" /usr/bin/mawk
ln -s /usr/bin/env myenv; ck abslink "$(./myenv echo hi)" hi; ck readlink "$(readlink myenv)" /usr/bin/env
ln -s /etc deep; ck abs-dir "$(head -c4 deep/passwd)" root; ck rel-abs "$(cd /root/projects/t; realpath deep/passwd)" /etc/passwd
printf '#!/usr/bin/env python3\nimport os,sys\nprint(os.getcwd(),sys.argv[0])\n' > s.py; chmod +x s.py; ck shebang "$(./s.py)" "/root/projects/t ./s.py"
printf 'echo noshebang $1\n' > n.sh; chmod +x n.sh; ck enoexec "$(./n.sh x)" "noshebang x"; ck enoexec-env "$(env ./n.sh y)" "noshebang y"
ck glob "$(echo /etc/host[s])" /etc/hosts; ck dotdot "$(head -c4 /../../etc/passwd)" root
ck tmp "$(f=$(mktemp); echo ${f%.*}; rm $f)" /tmp/tmp; ck subst "$(cat <(echo ps))" ps
ck find "$(find /etc -maxdepth 1 -name hostname -o -maxdepth 1 -name passwd | tail -1)" /etc/passwd
ck py "$(python3 -c 'import os,glob,tempfile,subprocess,pwd;print(glob.glob("/etc/pass*wd"),tempfile.mkdtemp()[:5],subprocess.check_output(["uname"]).decode().strip(),os.popen("echo p").read().strip(),os.system("true"),pwd.getpwuid(0).pw_dir)')" "['/etc/passwd'] /tmp/ Linux p 0 /root"
git init -q . 2>/dev/null; git config user.email a@b; git config user.name n; echo a>f; git add f s.py; git commit -qm m; ck git "$(git log --oneline | wc -l)$(git status --short | wc -l)" "13"
git clone -q . /tmp/cl$$ ; ck clone "$(cat /tmp/cl$$/f)" a; rm -rf /tmp/cl$$
ck rg "$(rg -c root /etc/passwd)" 1; ck stat "$(stat -c %u:%g /etc/passwd)" 0:0; ck chown "$(chown 0:0 f && echo y)" y
ck phone "$(echo z > /root/Phone/q; cat /root/Phone/q; cd /root/Phone; pwd; realpath q)" $'z\n/root/Phone\n/root/Phone/q'
ck xz "$(echo q | xz | xz -d)" q; ck dns "$(python3 -c 'import socket;print(socket.gethostbyname("localhost"))')" 127.0.0.1
ck iconv "$(printf '\xe9' | iconv -f latin1 -t utf8)" é; ck shm "$(echo 1 >/dev/shm/x; cat /tmp/x)" 1; ck hardlink "$(ln f f2 2>&1 | grep -c .)" 1
ck static "$(ldconfig -p | grep -c libc.so.6)" 1; ck dpkg "$(dpkg -s bash | grep -c Status)" 1; ck dpkgpipe "$(dpkg -l | grep -c ' git ')" 1
ck unix "$(python3 -c 'import socket,os;p="/tmp/"+"s"*80;s=socket.socket(1);s.bind(p);s.listen();c=socket.socket(1);c.connect(p);print(1);os.unlink(p)')" 1
ck nodefs "$(node -e 'const f=require("fs");f.writeFileSync("w","1");f.renameSync("w","w2");f.cpSync("w2","w3");console.log(f.realpathSync("deep"),f.realpathSync.native("deep"),require("child_process").execSync("echo c")+"",f.readdirSync("/opt").includes("node"),require("os").userInfo().username)' | tr '\n' ' ')" "/etc /etc c  true root "
ck npm "$(npm --version | wc -l)" 1; ck ps "$(ps -o comm= -p $$)" bash; ck ssh "$(ssh -G x 2>&1 | grep -c '^user root')" 1; ck gpg "$(gpg --version | wc -l | tr -d ' ' | grep -c .)" 1
ck err "$(cat /nonexist 2>&1)" "cat: /nonexist: No such file or directory"; /nope 2>/dev/null; ck 127 $? 127; ck less "$(echo l | less)" l; ck curl "$(curl -s file:///etc/debian_version)" trixie/sid
