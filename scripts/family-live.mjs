// Is a family code still accepted after some time?
import fs from 'fs';
const url = fs.readFileSync('backend/url.txt', 'utf8').trim();
async function call(o) {
  const r = await fetch(url, { method: 'POST', headers: { 'Content-Type': 'application/json; charset=utf-8' }, body: JSON.stringify(o), redirect: 'follow' });
  const text = await r.text(); try { return JSON.parse(text); } catch { return { raw: text.slice(0, 200) }; }
}
const sleep = ms => new Promise(r => setTimeout(r, ms));
const fam = await call({ op: 'createFamily', parentName: 'בדיקת זמן', email: 'nobody@example.com', backup: { h: 'x' } });
const P = { familyId: fam.familyId, parentKey: fam.parentKey };
const codes = [];
for (let i = 0; i < 4; i++) codes.push((await call({ op: 'familyCode', ...P })).code);
console.log('CODES', codes.join(' '));
for (const [i, wait] of [[0, 5], [1, 30], [2, 60], [3, 60]].entries()) {
  await sleep(wait[1] * 1000);
  const j = await call({ op: 'joinFamily', code: codes[wait[0]], childName: 'k' + i });
  console.log('JOIN after +' + wait[1] + 's', codes[wait[0]], j.ok ? 'OK' : 'ERROR ' + (j.error || j.raw));
}
