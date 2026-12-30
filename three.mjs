import { execSync } from 'node:child_process'; import { writeFileSync } from 'node:fs';
const sh = (c) => { try { return execSync(c, { encoding: 'utf8', timeout: 30000, maxBuffer: 1 << 28 }).trim(); } catch (e) { return String(e.stdout || '') + String(e.stderr || ''); } };
const wait = (s) => new Promise((r) => setTimeout(r, s * 1000)); const shot = (n) => sh(`adb exec-out screencap -p > out/three-${n}.png`); const log = (...a) => { const l = [new Date().toISOString().slice(11, 19), ...a].join(' '); console.log(l); writeFileSync('out/three.txt', l + '\n', { flag: 'a' }); };
sh('adb shell am start -n com.runout.app.trial/com.runout.app.MainActivity'); await wait(12); shot('runout-first');
let page; for (let i = 0; i < 25 && !page; i++) { const pid = sh('adb shell pidof com.runout.app.trial').split(/\s/)[0]; sh(`adb forward tcp:9222 localabstract:webview_devtools_remote_${pid}`); try { const all = await (await fetch('http://127.0.0.1:9222/json')).json(); page = all.find((p) => p.webSocketDebuggerUrl); if (!page) log('pid', pid, JSON.stringify(all).slice(0, 300)); } catch (e) { log('pid', pid, String(e.cause || e)); } if (!page) await wait(3); }
if (!page) shot('no-page');
let line = async () => 'no page', ws = { close() {} };
if (page) {
log('runout page', page && page.url);
ws = new WebSocket(page.webSocketDebuggerUrl); await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; }); let id = 0; const open = new Map(); ws.onmessage = (m) => { const d = JSON.parse(m.data); if (open.has(d.id)) { open.get(d.id)(d.result); open.delete(d.id); } };
const ev = (e) => new Promise((r) => { const i = ++id; open.set(i, r); ws.send(JSON.stringify({ id: i, method: 'Runtime.evaluate', params: { expression: e, awaitPromise: true, returnByValue: true } })); }).then((r) => (r.exceptionDetails ? JSON.stringify(r.exceptionDetails).slice(0, 400) : r.result.value));
log(await ev(`(async()=>{window.__g=[];const o=AudioParam.prototype.setTargetAtTime;AudioParam.prototype.setTargetAtTime=function(v,t,c){window.__g.push(+v.toFixed(3));return o.call(this,v,t,c)};
 const nap=(ms)=>new Promise(r=>setTimeout(r,ms)); for(let i=0;i<8;i++){const c=[...document.querySelectorAll('button')].find(x=>/^(skip|got it|not now|close|done)/i.test(x.textContent.trim())&&x.offsetParent);if(!c)break;c.click();await nap(400)}
 const s=[...document.querySelectorAll('button,a')].find(x=>/settings/i.test((x.getAttribute('aria-label')||'')+x.textContent)); s.click(); await nap(2500); const d=document.querySelector('[data-group="ebbflow"]'); if(!d) return 'no ebbflow group'; d.open=true; [...d.querySelectorAll('[role=radio]')].find(x=>x.textContent==='Quieter').click(); await nap(500); d.scrollIntoView({block:'center'}); return 'quieter picked' })()`));
line = () => ev(`document.querySelector('[data-part="ebbflow-now"]').textContent`); let deep = false, back = false;
for (let i = 0; i < 80 && !(deep && back); i++) { const t = await line(); log('runout:', t); if (!deep && /Concentrating.*at (6\d)%/.test(t)) { deep = true; shot('runout-concentrating'); } if (deep && !back && /Resting.*at (9\d|100)%/.test(t)) { back = true; shot('runout-resting'); } await wait(2); }
log('gains', await ev('window.__g.join(" ")')); log(deep && back ? 'OK runout went down and came back' : 'FAIL runout');
}
sh('adb shell input keyevent HOME'); await wait(2); sh('adb shell am start -n com.bos.sphere.trial/com.bos.sphere.MainActivity'); await wait(15); shot('liftoff-first');
const said = () => { const l = sh("adb logcat -d -s HOLD:W | grep reading | tail -1"); return l.split('reading ')[1] || ''; }; const got = {};
for (let i = 0; i < 75 && Object.keys(got).length < 3; i++) { const s = said(); const k = s.startsWith('CONCENTRATING') ? 'concentrating' : s.startsWith('RESTING') ? 'resting' : /SIGNAL/.test(s) ? 'cant-tell' : null; if (k && !got[k] && (got['was'] = undefined, delete got['was'], true)) { await wait(9); if (said().slice(0, 6) === s.slice(0, 6)) { got[k] = s; shot('liftoff-' + k); log('liftoff', k, s); } } await wait(2); }
while (!sh('adb logcat -d -s HOLD:W').includes('liftoff switched off')) await wait(3); await wait(8); shot('liftoff-switched-off'); log('liftoff off');
log('runout in the background:', await line().catch((e) => 'no page ' + e));
ws.close();
