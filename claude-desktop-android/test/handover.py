# Checks the hand-over in native/run.c. Runs inside proot, with the server started outside it.
import subprocess as s,os,time,signal
B='/opt/cda-direct/bash'
def ck(n,a,b): print('ok  ' if a==b else 'FAIL',n,'' if a==b else (a,b))
e=dict(os.environ,PATH='/opt/cda-direct:'+os.environ['PATH'],X='1 2')
r=s.run([B,'-c','echo "$X|$PWD|$1"; cat; echo e >&2; exit 7','n','a b'],input=b'in',capture_output=True,cwd='/root/projects/t',env=e); ck('basic',(r.stdout,r.stderr,r.returncode),(b'1 2|/root/projects/t|a b\nin',b'e\n',7))
r=s.run([B,'-c','grep TracerPid /proc/self/status; which git'],capture_output=True,env=e); ck('untraced',r.stdout,b'TracerPid:\t0\n/usr/bin/git\n')
ck('killed',s.run([B,'-c','kill -9 $$'],env=e).returncode,-9)
p=s.Popen([B,'-c','echo $$; sleep 777'],stdout=s.PIPE,env=e,start_new_session=True); pid=int(p.stdout.readline()); os.killpg(p.pid,signal.SIGKILL); p.wait(); time.sleep(.3); ck('kill reaches',os.path.exists(f'/proc/{pid}'),False)
p=s.Popen([B,'-c','trap "echo got; exit 3" TERM; echo r; while :; do sleep .05; done'],stdout=s.PIPE,env=e); p.stdout.readline(); p.send_signal(15); ck('term',(p.stdout.read(),p.wait()),(b'got\n',3))
t=time.time(); r=s.run([B,'-c','sleep 60 & echo x'],env=e,stdout=s.DEVNULL); ck('background',time.time()-t<2,True)
ck('git',s.run(['git','-C','/root/projects/t','log','--oneline'],env=e,capture_output=True).stdout.count(b'\n'),1)
ck('big',len(s.run([B,'-c','head -c 3000000 /dev/zero'],env=e,capture_output=True).stdout),3000000)
r_,w_=os.pipe(); os.write(w_,b'fd'); os.close(w_); ck('extra file',s.run([B,'-c',f'cat <&{r_}'],env=e,capture_output=True,pass_fds=[r_]).stdout,b'fd')
r=[s.Popen([B,'-c',f'exit {i}'],env=e) for i in range(40)]; ck('parallel',[p.wait() for p in r],list(range(40)))
def T(n,c,env):
  t=time.time(); s.run(c,env=env,capture_output=True); print(f'{n:34}{(time.time()-t)*1e3:.0f} ms')
w='for i in $(seq 100); do /bin/true; done; for i in 1 2 3 4 5 6 7 8 9 10; do git -C /root/projects/t status; done; find /usr -type f | xargs ls -l | wc -l'
T('shell work, handed over',[B,'-c',w],e); T('shell work, in proot',['/usr/bin/bash','-c',w],dict(os.environ)); T('empty command, handed over',[B,'-c','true'],e); T('empty command, in proot',['/usr/bin/bash','-c','true'],dict(os.environ))
