// Joins the family whose code is in scripts/code.txt (diagnostic: is a real parent's code accepted?).
import fs from 'fs';
const url = fs.readFileSync('backend/url.txt', 'utf8').trim();
const code = fs.readFileSync('scripts/code.txt', 'utf8').trim();
const t = Date.now();
const r = await fetch(url, { method: 'POST', headers: { 'Content-Type': 'application/json; charset=utf-8' },
  body: JSON.stringify({ op: 'joinFamily', code, childName: 'בדיקה (אפשר להתעלם)' }), redirect: 'follow' });
const text = await r.text();
const j = JSON.parse(text);
console.log('JOIN', code, r.status, (Date.now() - t) + 'ms', j.ok ? 'OK parentName=' + j.parentName : 'ERROR ' + j.error, new Date().toISOString());
