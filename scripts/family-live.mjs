// Live check of the deployed family server: create a family, get a code, join with it.
import fs from 'fs';
const url = fs.readFileSync('backend/url.txt', 'utf8').trim();
async function call(o) {
  const t = Date.now();
  const r = await fetch(url, { method: 'POST', headers: { 'Content-Type': 'application/json; charset=utf-8' }, body: JSON.stringify(o), redirect: 'follow' });
  const text = await r.text();
  console.log(o.op, r.status, (Date.now() - t) + 'ms', text.slice(0, 300));
  try { return JSON.parse(text); } catch { return {}; }
}
await call({ op: 'ping' });
const fam = await call({ op: 'createFamily', parentName: 'בדיקה אוטומטית', email: 'nobody@example.com', backup: { h: 'x' } });
const P = { familyId: fam.familyId, parentKey: fam.parentKey };
const fc = await call({ op: 'familyCode', ...P });
const fc2 = await call({ op: 'familyCode', ...P });
const j1 = await call({ op: 'joinFamily', code: fc.code, childName: 'ילד1' });
const j2 = await call({ op: 'joinFamily', code: fc2.code, childName: 'ילד2' });
console.log('RESULT join with first code:', j1.ok ? 'OK' : j1.error, '| join with second code:', j2.ok ? 'OK' : j2.error);
