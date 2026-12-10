// Read-only check of the live family server: does it answer, how fast, and does storage work?
// Uses only calls that change nothing (a made-up family id → "auth", a made-up code → "bad_code").
import fs from 'fs';
const url = fs.readFileSync('backend/url.txt', 'utf8').trim();
async function call(o) {
  const t = Date.now();
  try {
    const r = await fetch(url, { method: 'POST', headers: { 'Content-Type': 'application/json; charset=utf-8' }, body: JSON.stringify(o), redirect: 'follow' });
    const text = await r.text();
    let j; try { j = JSON.parse(text); } catch { j = { raw: text.replace(/\s+/g, ' ').slice(0, 300) }; }
    return { ms: Date.now() - t, status: r.status, ...j };
  } catch (e) { return { ms: Date.now() - t, fail: String(e) }; }
}
const g = await fetch(url, { redirect: 'follow' }).then(r => r.text()).catch(e => 'ERR ' + e);
console.log('GET', g.replace(/<[^>]+>/g, '').trim().slice(0, 120));
for (let i = 0; i < 6; i++) {
  console.log('SYNC', JSON.stringify(await call({ op: 'childSync', familyId: 'healthcheck', deviceId: 'x', deviceKey: 'y', policyVersion: 0 })));
  console.log('CODE', JSON.stringify(await call({ op: 'joinFamily', code: '000000', childName: 'health' })));
}
