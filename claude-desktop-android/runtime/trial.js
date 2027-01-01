'use strict';
// Direct mode runs Claude Code without proot only after that exact version has worked here. Each one is tried once in the
// background: it writes, reads and runs a command for a made-up API on this phone, with empty settings and no account.
// Until it passes, or once it has crashed, native/direct.c finds no mark and starts it in proot.
const cp = require('node:child_process'), fs = require('node:fs'), http = require('node:http'), os = require('node:os'), path = require('node:path');
const MARKS = process.env.CDA_MARKS || '/data/data/dev.deskcompat/files/g/ok', CRASH = new Set(['SIGSYS', 'SIGSEGV', 'SIGILL', 'SIGBUS', 'SIGABRT', 'SIGTRAP']);
const log = (...a) => console.error('[trial]', ...a);
const mark = (file) => { const s = fs.statSync(file); return path.join(MARKS, [s.ino, s.size, Math.floor(s.mtimeMs / 1000)].map((n) => n.toString(16)).join('-')); };
const size = (f) => { try { return fs.statSync(f).size; } catch { return 0; } };

function api(steps, done) {
  let n = 0;
  return http.createServer((q, r) => { let b = ''; q.on('data', (d) => (b += d)).on('end', () => {
    let j = {}; try { j = JSON.parse(b); } catch {}
    if (!/\/messages(\?|$)/.test(q.url)) { r.writeHead(200, { 'content-type': 'application/json' }); return r.end('{"input_tokens":1}'); }
    const got = (j.messages || []).flatMap((m) => (Array.isArray(m.content) ? m.content : [])).filter((c) => c.type === 'tool_result'), step = j.tools?.length ? steps[got.length] : null;
    if (got.length) done[got.length - 1] = JSON.stringify(got.at(-1).content);
    const ev = (type, d) => r.write(`event: ${type}\ndata: ${JSON.stringify({ type, ...d })}\n\n`);
    r.writeHead(200, { 'content-type': 'text/event-stream' });
    ev('message_start', { message: { id: `msg_${n++}`, type: 'message', role: 'assistant', model: j.model, content: [], stop_reason: null, usage: { input_tokens: 1, output_tokens: 1 } } });
    ev('content_block_start', { index: 0, content_block: step ? { type: 'tool_use', id: `toolu_${n}`, name: step[0], input: {} } : { type: 'text', text: '' } });
    ev('content_block_delta', { index: 0, delta: step ? { type: 'input_json_delta', partial_json: JSON.stringify(step[1]) } : { type: 'text_delta', text: 'done' } });
    ev('content_block_stop', { index: 0 }); ev('message_delta', { delta: { stop_reason: step ? 'tool_use' : 'end_turn' }, usage: { output_tokens: 1 } }); ev('message_stop', {}); r.end(); }); });
}

async function passes(file, limit = 90000) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'cda-trial-')), made = path.join(dir, 'sub', 'made.txt'), done = [];
  const steps = [['Write', { file_path: made, content: 'trial-one\n' }], ['Read', { file_path: made }], ['Bash', { command: 'pwd; cat sub/made.txt; git --version; grep TracerPid /proc/self/status' }]];
  const server = api(steps, done); let out = '', p;
  try {
    await new Promise((ok, no) => server.on('error', no).listen(0, '127.0.0.1', ok));
    const env = { PATH: process.env.PATH, HOME: dir, CLAUDE_CONFIG_DIR: path.join(dir, 'config'), TMPDIR: dir, SHELL: '/bin/bash', LANG: 'C.UTF-8', CDA_TRY: '1', DISABLE_AUTOUPDATER: '1', CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1', ANTHROPIC_API_KEY: 'none', ANTHROPIC_BASE_URL: `http://127.0.0.1:${server.address().port}` };
    p = spawn(file, ['-p', '--input-format', 'stream-json', '--output-format', 'stream-json', '--verbose', '--allowedTools', 'Write,Read,Bash'], { cwd: dir, env, stdio: 'pipe' });
    p.stdout.on('data', (d) => (out += d)); p.stderr.on('data', (d) => (out += d)); p.stdin.on('error', () => {});
    p.stdin.end(`${JSON.stringify({ type: 'user', message: { role: 'user', content: 'go' }, parent_tool_use_id: null, session_id: '' })}\n`);
    const timer = setTimeout(() => p.kill('SIGKILL'), limit); const end = await new Promise((ok) => p.on('error', (e) => ok(e.message)).on('close', (c, s) => ok(s || c))); clearTimeout(timer);
    const fine = end === 0 && /"subtype":"success"/.test(out) && /trial-one/.test(done[1]) && ['trial-one', 'git version', 'TracerPid:\\t0', path.basename(dir)].every((t) => done[2]?.includes(t));
    if (!fine) log('ended with', end, done.length, 'steps', out.slice(-400)); return fine;
  } finally { server.closeAllConnections(); server.close(); fs.rmSync(dir, { recursive: true, force: true, maxRetries: 3 }); }
}

const spawn = cp.spawn; let running = false;
async function check(file) {
  const m = mark(file); if (running || fs.existsSync(m) || size(`${m}.no`) >= 2) return; running = true;
  try { if (await passes(file)) { fs.writeFileSync(m, ''); log('Claude Code runs without proot from now on'); } else fs.appendFileSync(`${m}.no`, 'x'); } catch (e) { log(e.message); } finally { running = false; }
}
// Claude Desktop often starts it through a helper of its own: "disclaimer --pgroup -- /path/claude ...".
const target = (file, args) => { const f = path.basename(String(file)) === 'disclaimer' && Array.isArray(args) ? args[args.indexOf('--') + 1] : file; return typeof f === 'string' && path.isAbsolute(f) && path.basename(f) === 'claude' ? f : null; };
const crashed = (code, sig) => CRASH.has(sig) || [...CRASH].some((s) => code === 128 + os.constants.signals[s]);
/** Notices which Claude Code is used, tries it once things are quiet, and takes its mark away if it crashes. */
function watch(wait = 20000) {
  if (!fs.existsSync(MARKS)) return;
  cp.spawn = function (file, ...rest) {
    const p = spawn.call(this, file, ...rest);
    const claude = target(file, rest[0]); if (claude) try {
      const m = mark(claude), ok = fs.existsSync(m), no = size(`${m}.no`) >= 2; log('Claude Code starts', ok ? 'without proot' : no ? 'in proot: it did not pass here' : 'in proot, to be tried soon'); if (!ok && !no) setTimeout(() => check(claude), wait).unref();
      p.on('exit', (c, s) => { if (crashed(c, s) && fs.existsSync(m)) { log('crashed with', s || c); fs.writeFileSync(`${m}.no`, 'xx'); fs.rmSync(m, { force: true }); } });
    } catch {}
    return p;
  };
}
module.exports = { watch, check, passes };
