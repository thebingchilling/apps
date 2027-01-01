'use strict';
// Builds the document-start script for one web view. Preloads are embedded as functions, never eval'd,
// because the pages they run in (claude.ai) forbid eval through their content security policy.
const fs = require('node:fs'), path = require('node:path'); const page = fs.readFileSync(path.join(__dirname, 'page.js'), 'utf8'), touch = fs.readFileSync(path.join(__dirname, 'touch.js'), 'utf8'), bare = fs.readFileSync(path.join(__dirname, 'bare.js'), 'utf8'), frame = fs.readFileSync(path.join(__dirname, 'frame.js'), 'utf8');
module.exports = (preload, cfg) => `(()=>{const port=window.__cdaPost;try{delete window.__cdaPost}catch{}${bare.trim()}
if(window!==window.top){if(port&&typeof port!=='function'){${frame.trim()}}return;}
if(!port||location.href==='about:blank')return;${touch.trim()}
const cfg=${JSON.stringify(cfg)};cfg.doc=Math.random().toString(36).slice(2);
cfg.preload=[${preload.map((p) => `{file:${JSON.stringify(p.file)},run:function(require,process,module,exports,global,Buffer,setImmediate,clearImmediate){${p.code}\n}}`).join(',')}];
const receive=${page.trim()}(cfg,port,location.origin+'/__cda_sync__');if(typeof port==='function')Object.defineProperty(window,'__cdaReceive',{value:receive,configurable:true});})()`;
