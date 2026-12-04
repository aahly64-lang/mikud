// Runs Code.gs against small fakes of the Apps Script services and walks the whole family flow.
// node backend/test.js  (exit code 1 on failure)
const fs = require('fs');
const crypto = require('crypto');
const assert = require('assert');

const props = {};
const cache = {};
let fakeHour = 10;
const mails = [];
const g = {
  PropertiesService: { getScriptProperties: () => ({
    getProperty: k => (k in props ? props[k] : null), setProperty: (k, v) => { props[k] = v; }, deleteProperty: k => { delete props[k]; } }) },
  LockService: { getScriptLock: () => ({ waitLock() {}, releaseLock() {} }) },
  Utilities: {
    getUuid: () => crypto.randomUUID(), DigestAlgorithm: { SHA_256: 'sha256' }, Charset: { UTF_8: 'utf8' },
    formatDate: (d, tz, f) => f === 'H' ? String(fakeHour) : f === 'HH:mm' ? '12:00' : '2026-12-04',
    computeDigest: (alg, s) => [...crypto.createHash('sha256').update(s, 'utf8').digest()].map(b => (b > 127 ? b - 256 : b)),
  },
  MailApp: { sendEmail: m => mails.push(m) },
  CacheService: { getScriptCache: () => ({ get: k => cache[k] || null, put: (k, v) => { cache[k] = v; } }) },
  ContentService: { MimeType: { JSON: 'json' }, createTextOutput: t => ({ setMimeType: () => ({ text: t }) }) },
  ScriptApp: { getService: () => ({ getUrl: () => 'https://script.example/exec' }) },
  HtmlService: { createHtmlOutput: h => h, createTemplate: () => ({ evaluate: () => ({ setTitle: () => ({ addMetaTag: () => 'page' }) }) }) },
};
const code = fs.readFileSync(__dirname + '/Code.gs', 'utf8');
const api = new Function(...Object.keys(g), code + '\nreturn {doPost, decideFromEmail};')(...Object.values(g));
const call = o => JSON.parse(api.doPost({ postData: { contents: JSON.stringify(o) } }).text);

const fam = call({ op: 'createFamily', parentName: 'אבי', email: 'Parent@Example.com', backup: { salt: 's', hash: 'h' } });
assert.ok(fam.ok && fam.parentKey);
const P = { familyId: fam.familyId, parentKey: fam.parentKey };

assert.ok(call({ op: 'testEmail', ...P }).ok);
assert.strictEqual(mails.at(-1).to, 'parent@example.com');
assert.strictEqual(call({ op: 'testEmail', familyId: fam.familyId, parentKey: 'wrong' }).error, 'auth');

const fc = call({ op: 'familyCode', ...P });
assert.match(fc.code, /^\d{6}$/);
assert.strictEqual(call({ op: 'joinFamily', code: '000000', childName: 'x' }).error, 'bad_code');
const kid = call({ op: 'joinFamily', code: fc.code, childName: 'יוסי' });
assert.ok(kid.ok && kid.deviceKey && kid.backup.hash === 'h');
assert.strictEqual(call({ op: 'joinFamily', code: fc.code, childName: 'again' }).error, 'bad_code', 'family code works once');
const C = { familyId: kid.familyId, deviceId: kid.deviceId, deviceKey: kid.deviceKey };

const rq = call({ op: 'requestRelease', ...C, minutes: 30, reason: 'שיעורי בית' });
assert.ok(rq.ok);
const m = mails.at(-1);
assert.match(m.subject, /יוסי/);
const link = m.htmlBody.match(/op=decide&r=(\w+)&t=(\w+)&a=approve/);
assert.ok(link, 'approve link in email');
assert.strictEqual(call({ op: 'childSync', ...C, requestId: rq.requestId }).request.status, 'pending');
assert.strictEqual(call({ op: 'parentState', ...P }).requests.length, 1);
assert.match(api.decideFromEmail(link[1], 'badtoken', 'approve'), /לא נמצאה/);
assert.match(api.decideFromEmail(link[1], link[2], 'approve'), /אישרת/);
const st = call({ op: 'childSync', ...C, requestId: rq.requestId });
assert.deepStrictEqual([st.request.status, st.request.minutes], ['approved', 30]);
assert.strictEqual(call({ op: 'parentState', ...P }).requests.length, 0);

// in-app decision
const rq2 = call({ op: 'requestRelease', ...C, minutes: 15 });
assert.strictEqual(call({ op: 'decide', ...P, requestId: rq2.requestId, approve: false }).status, 'denied');
assert.strictEqual(call({ op: 'childSync', ...C, requestId: rq2.requestId }).request.status, 'denied');

// backup password change reaches the child
call({ op: 'setBackup', ...P, backup: { salt: 's2', hash: 'h2' } });
assert.strictEqual(call({ op: 'childSync', ...C }).backup.hash, 'h2');

// child "forgot password": code emailed to the parent
call({ op: 'childRecoverySend', ...C });
const rc = mails.at(-1).subject.match(/(\d{6})/)[1];
assert.strictEqual(call({ op: 'childRecoveryVerify', ...C, code: rc === '111111' ? '222222' : '111111' }).error, 'wrong');
assert.ok(call({ op: 'childRecoveryVerify', ...C, code: rc }).ok);
assert.strictEqual(call({ op: 'childRecoveryVerify', ...C, code: rc }).error, 'expired', 'one use');

// parent lost the phone: restore by email, old key stops working
call({ op: 'restoreSend', email: 'parent@example.com' });
const resCode = mails.at(-1).subject.match(/(\d{6})/)[1];
const restored = call({ op: 'restoreVerify', email: 'PARENT@example.com', code: resCode });
assert.ok(restored.ok && restored.familyId === fam.familyId);
assert.strictEqual(call({ op: 'parentState', ...P }).error, 'auth');
assert.ok(call({ op: 'parentState', familyId: fam.familyId, parentKey: restored.parentKey }).ok);
const P2 = () => ({ familyId: fam.familyId, parentKey: restored.parentKey });

// ---- remote parent control (server version 2)
const kidId = kid.deviceId;
assert.strictEqual(call({ op: 'setPolicy', ...P2(), deviceId: 'nope', policy: {} }).error, 'not_found');
const sp = call({ op: 'setPolicy', ...P2(), deviceId: kidId, policy: { lockUntil: 123, windows: [{ days: [1], startMin: 1320, endMin: 420 }], dailyReport: true, tamperAlerts: true } });
assert.ok(sp.ok && sp.version > 0);
let cs = call({ op: 'childSync', ...C, policyVersion: 0, status: { scr: 75, top: [{ n: 'YouTube', m: 40 }] }, apps: [['com.a', 'A'], ['com.b', 'B']] });
assert.strictEqual(cs.policy.lockUntil, 123, 'child gets the new policy');
assert.strictEqual(cs.serverVersion, 2);
assert.strictEqual(call({ op: 'childSync', ...C, policyVersion: sp.version }).policy, undefined, 'no policy when up to date');
const ps = call({ op: 'parentState', ...P2() });
const ck = ps.children.find(c => c.id === kidId);
assert.ok(ck.seen > 0 && ck.status.scr === 75 && ck.policy.lockUntil === 123);
assert.deepStrictEqual(call({ op: 'childApps', ...P2(), deviceId: kidId }).apps, [['com.a', 'A'], ['com.b', 'B']]);
// tamper event → one email, then throttled
let before = mails.length;
call({ op: 'childSync', ...C, events: [{ type: 'uninstall_try', at: Date.now() }, { type: 'bogus' }] });
assert.strictEqual(mails.length, before + 1, 'tamper email');
assert.match(mails.at(-1).subject, /למחוק/);
call({ op: 'childSync', ...C, events: [{ type: 'settings_try', at: Date.now() }] });
assert.strictEqual(mails.length, before + 1, 'tamper emails throttled');
assert.strictEqual(call({ op: 'parentState', ...P2() }).children.find(c => c.id === kidId).events.length, 2);
// daily report: only after 20:00, once a day
before = mails.length;
fakeHour = 21;
call({ op: 'childSync', ...C });
call({ op: 'childSync', ...C });
fakeHour = 10;
assert.strictEqual(mails.length, before + 1, 'one daily report');
assert.match(mails.at(-1).htmlBody, /1 ש׳ 15 ד׳/);
// big app lists are cut to fit a property
const many = Array.from({ length: 600 }, (_, i) => ['com.example.app' + i, 'App number ' + i]);
call({ op: 'childSync', ...C, apps: many });
const got = call({ op: 'childApps', ...P2(), deviceId: kidId }).apps;
assert.ok(got.length > 50 && JSON.stringify(got).length <= 8500);
// removing a child clears its data
assert.ok(call({ op: 'clearEvents', ...P2(), deviceId: kidId }).ok);
assert.strictEqual(call({ op: 'parentState', ...P2() }).children.find(c => c.id === kidId).events.length, 0);

// email rate limit
let limited = false;
for (let i = 0; i < 12; i++) if (call({ op: 'requestRelease', ...C, minutes: 15 }).error === 'too_many_emails') limited = true;
assert.ok(limited, 'emails are rate limited');

console.log('backend test: all passed (' + mails.length + ' emails)');
