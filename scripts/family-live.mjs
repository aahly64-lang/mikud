// Mimic the parent phone: it polls parentState every 20 s while the code waits.
import fs from 'fs';
const url = fs.readFileSync('backend/url.txt', 'utf8').trim();
async function call(o) {
  const r = await fetch(url, { method: 'POST', headers: { 'Content-Type': 'application/json; charset=utf-8' }, body: JSON.stringify(o), redirect: 'follow' });
  const text = await r.text(); try { return JSON.parse(text); } catch { return { raw: text.slice(0, 200) }; }
}
const sleep = ms => new Promise(r => setTimeout(r, ms));
const fam = await call({ op: 'createFamily', parentName: 'בדיקת סקר', email: 'nobody@example.com', backup: { h: 'x' } });
const P = { familyId: fam.familyId, parentKey: fam.parentKey };
const st0 = await call({ op: 'parentState', ...P }); console.log('STATE', JSON.stringify(st0).slice(0, 150));
const c = (await call({ op: 'familyCode', ...P })).code; console.log('CODE', c);
for (let i = 0; i < 4; i++) { await sleep(20000); const s = await call({ op: 'parentState', ...P }); console.log('STATE', s.ok ? 'ok' : s.error || s.raw); }
const j = await call({ op: 'joinFamily', code: c, childName: 'k' });
console.log('JOIN after polling', j.ok ? 'OK' : 'ERROR ' + (j.error || j.raw));
