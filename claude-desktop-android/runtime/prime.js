'use strict';
// Starts a freshly downloaded version once with nobody watching, so its compiled code is kept before the first real start.
// It gets a throwaway home, and is ended before it does anything beyond starting. usage: node prime.js <resources dir>
const cp = require('node:child_process'), fs = require('node:fs'), net = require('node:net'), path = require('node:path'), os = require('node:os');
const resources = path.resolve(process.argv[2]), kept = path.join(resources, '..', 'code-cache'), dir = fs.mkdtempSync(path.join(os.tmpdir(), 'cda-prime-')), sock = path.join(dir, 's');
const p = cp.spawn(process.execPath, [path.join(__dirname, 'boot.js'), resources], { env: { ...process.env, HOME: dir, CDA_SOCKET: sock, CDA_HEALTHY: '', CDA_REPORT: '' }, stdio: 'ignore' });
const count = () => { try { return fs.readdirSync(kept).filter((f) => !f.endsWith('.part') && f !== 'starting').length; } catch { return 0; } };
const end = (code) => { p.kill('SIGKILL'); p.once('close', () => { fs.rmSync(dir, { recursive: true, force: true, maxRetries: 3 }); process.exit(code); }); if (p.exitCode !== null) process.exit(code); };
let started = false; p.on('exit', () => { if (!started) { console.error('did not start'); end(1); } }); setTimeout(() => end(1), 240000);
const wait = setInterval(() => { if (!fs.existsSync(sock)) return; clearInterval(wait);
  const s = net.connect(sock), send = (m) => s.write(JSON.stringify(m) + '\n'); let rest = ''; s.on('error', () => {});
  s.on('data', (d) => { rest += d; const l = rest.split('\n'); rest = l.pop(); for (const x of l) { const m = JSON.parse(x); if (m.id) send({ re: m.id, result: m.t === 'cookies.get' ? [] : m.t === 'wc.load' ? {} : null });
    if (m.t !== 'wc.load' || started || !m.url.startsWith('https://claude.ai')) continue; started = true; setTimeout(() => send({ t: 'lifecycle', foreground: false }), 1500);
    let n = 0, same = 0; setInterval(() => { const c = count(); same = c && c === n ? same + 1 : 0; n = c; if (same === 3) end(0); }, 1000); } }); }, 50);
