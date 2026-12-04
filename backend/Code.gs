/**
 * Mikud family server – runs as a Google Apps Script web app in the parent's own Google account.
 * Stores only what pairing needs (no app usage, no browsing, no messages) and sends emails from that
 * account: release requests with Approve / Deny buttons, recovery codes and a test email.
 *
 * Deploy: Deploy → New deployment → Web app → Execute as: Me, Who has access: Anyone.
 * The app talks to it with JSON POSTs: {"op": "...", ...}. Every op except createFamily, joinFamily,
 * restoreSend/restoreVerify and ping needs a key the server handed out (parentKey / deviceKey).
 */
var VERSION = 2;
var P = PropertiesService.getScriptProperties();
var CODE_TTL = 10 * 60 * 1000;          // family code
var REQUEST_TTL = 60 * 60 * 1000;       // release request
var RECOVERY_TTL = 30 * 60 * 1000;      // emailed recovery code
var MAX_EMAILS_PER_HOUR = 8;
var TZ = 'Asia/Jerusalem';
var ALERT_GAP = 20 * 60 * 1000;         // tamper alert emails: at most one per child per 20 minutes
var REPORT_HOUR = 20;                   // daily report email after 20:00
var EVENT_NAMES = {
  uninstall_try: 'ניסה/תה למחוק את מיקוד', settings_try: 'ניסה/תה לפתוח את ההגדרות של מיקוד (כיבוי / מחיקה)',
  a11y_off: 'ההרשאה של מיקוד (נגישות) כובתה', admin_off_try: 'ניסה/תה לכבות את ההגנה מפני מחיקה',
  vpn_off: 'סינון הרשת כובה', vpn_refused: 'סינון הרשת לא אושר בטלפון', rejoined: 'הטלפון התחבר מחדש למשפחה (אולי מיקוד הותקן מחדש)',
};

function doPost(e) {
  var req;
  try { req = JSON.parse(e.postData.contents); } catch (x) { return json_({ error: 'bad_json' }); }
  var lock = LockService.getScriptLock();
  lock.waitLock(15000);
  try {
    var f = OPS[req.op];
    if (!f) return json_({ error: 'bad_op' });
    return json_(f(req));
  } catch (err) {
    return json_({ error: String(err && err.message || err) });
  } finally {
    lock.releaseLock();
  }
}

/** Links in the request email open a confirmation page (no change on a plain GET – mail scanners click links). */
function doGet(e) {
  var p = e.parameter || {};
  if (p.op === 'decide') {
    var r = get_('req_' + p.r);
    var t = HtmlService.createTemplate(PAGE);
    t.r = r && r.token === p.t ? r : null;
    t.rid = p.r || ''; t.tok = p.t || ''; t.a = p.a === 'approve' ? 'approve' : 'deny';
    t.expired = !!(t.r && (Date.now() - t.r.created > REQUEST_TTL));
    return t.evaluate().setTitle('מיקוד').addMetaTag('viewport', 'width=device-width, initial-scale=1');
  }
  return HtmlService.createHtmlOutput('<p dir="rtl">השרת של מיקוד פועל ✅ (גרסה ' + VERSION + ')</p>');
}

/** Called from the confirmation page's button. */
function decideFromEmail(rid, tok, action) {
  var lock = LockService.getScriptLock(); lock.waitLock(15000);
  try {
    var r = get_('req_' + rid);
    if (!r || r.token !== tok) return 'הבקשה לא נמצאה.';
    if (r.status !== 'pending') return r.status === 'approved' ? 'הבקשה כבר אושרה.' : 'כבר החלטת על הבקשה הזו.';
    if (Date.now() - r.created > REQUEST_TTL) return 'הבקשה פגה (עברה יותר משעה).';
    r.status = action === 'approve' ? 'approved' : 'denied'; r.decidedAt = Date.now();
    put_('req_' + rid, r);
    return action === 'approve'
      ? '✅ אישרת ל' + r.childName + ' ' + r.minutes + ' דקות. הטלפון שלו ישתחרר תוך כמה שניות.'
      : '❌ דחית את הבקשה של ' + r.childName + '.';
  } finally { lock.releaseLock(); }
}

var OPS = {
  ping: function () { return { ok: true, version: VERSION }; },

  /** Parent phone: new family. backup = {salt, hash} computed on the phone (the password never leaves it). */
  createFamily: function (q) {
    var email = cleanEmail_(q.email);
    var fid = id_(), pkey = id_() + id_();
    var fam = { id: fid, parentName: s_(q.parentName, 30) || 'הורה', email: email, parentKeyHash: h_(pkey),
      backup: q.backup || null, children: {}, created: Date.now(), mails: [] };
    put_('fam_' + fid, fam);
    put_('email_' + h_(email), { fid: fid });
    return { ok: true, familyId: fid, parentKey: pkey };
  },

  /** Sends a test email to the recovery address, so the parent sees it really arrives. */
  testEmail: function (q) {
    var fam = parent_(q);
    mail_(fam, '✅ מיקוד – בדיקת מייל', '<p>זה מייל בדיקה ממיקוד.</p><p>אם הוא הגיע – הכול מוכן: לכאן יגיעו בקשות שחרור וקודי שחזור.</p>');
    return { ok: true };
  },

  /** Parent phone: a short one-time code the child's phone types once (10 minutes). */
  familyCode: function (q) {
    var fam = parent_(q);
    var code;
    for (var i = 0; i < 20; i++) { code = String(100000 + Math.floor(Math.random() * 900000)); if (!liveCode_(code)) break; }
    put_('code_' + code, { fid: fam.id, exp: Date.now() + CODE_TTL });
    return { ok: true, code: code, expiresAt: Date.now() + CODE_TTL };
  },

  /** Child phone: join with the family code. */
  joinFamily: function (q) {
    var c = liveCode_(s_(q.code, 6));
    if (!c) return { error: 'bad_code' };
    put_('code_' + s_(q.code, 6), null); // one use
    var fam = get_('fam_' + c.fid);
    if (!fam) return { error: 'bad_code' };
    var did = id_(), dkey = id_() + id_();
    var cname = s_(q.childName, 30) || 'הילד';
    var again = Object.keys(fam.children).some(function (k) { return fam.children[k].name === cname; });
    fam.children[did] = { name: cname, keyHash: h_(dkey), joined: Date.now() };
    put_('fam_' + fam.id, fam);
    if (again) try { mail_(fam, 'ℹ️ מיקוד: ' + cname + ' – ' + EVENT_NAMES.rejoined,
      '<p>הטלפון של <b>' + esc_(cname) + '</b> התחבר מחדש למשפחה.</p><p>אם לא אתה חיברת אותו – ייתכן שמיקוד נמחק והותקן מחדש. ההגדרות שקבעת יעברו אליו אוטומטית.</p>'); } catch (x) {}
    return { ok: true, familyId: fam.id, deviceId: did, deviceKey: dkey, parentName: fam.parentName, backup: fam.backup };
  },

  /** Child phone: ask for free time. The parent gets an email with Approve / Deny. */
  requestRelease: function (q) {
    var x = child_(q), fam = x.fam, ch = x.child;
    var minutes = Math.max(5, Math.min(240, parseInt(q.minutes, 10) || 15));
    var rid = id_(), tok = id_();
    var r = { id: rid, fid: fam.id, did: q.deviceId, childName: ch.name, minutes: minutes, reason: s_(q.reason, 200),
      token: tok, status: 'pending', created: Date.now() };
    put_('req_' + rid, r);
    var open = fam.open || []; open.push(rid); fam.open = open.slice(-20); put_('fam_' + fam.id, fam);
    var base = ScriptApp.getService().getUrl();
    var link = function (a) { return base + '?op=decide&r=' + rid + '&t=' + tok + '&a=' + a; };
    mail_(fam, '🔓 ' + ch.name + ' מבקש/ת ' + minutes + ' דקות חופש',
      '<p><b>' + esc_(ch.name) + '</b> מבקש/ת שחרור של החסימה ל-<b>' + minutes + ' דקות</b>.</p>' +
      (r.reason ? '<p>הסיבה: ' + esc_(r.reason) + '</p>' : '') +
      '<p style="margin:24px 0">' + btn_(link('approve'), '✅ לאשר', '#1f7a5c') + ' &nbsp; ' + btn_(link('deny'), '❌ לדחות', '#b3261e') + '</p>' +
      '<p style="color:#666">הבקשה בתוקף לשעה. אפשר לאשר גם מתוך מיקוד בטלפון שלך.</p>');
    return { ok: true, requestId: rid };
  },

  /** Child phone: status of a request + current backup password (synced from the parent). */
  childSync: function (q) {
    var x = child_(q), fam = x.fam, did = s_(q.deviceId, 64);
    var res = { ok: true, parentName: fam.parentName, backup: fam.backup, emailHint: hint_(fam.email), serverVersion: VERSION };
    seen_(did);
    var pol = get_('pol_' + did);
    if (pol && (pol.version || 0) > (Number(q.policyVersion) || 0)) res.policy = pol;
    if (q.status && typeof q.status === 'object') { var stt = q.status; stt.at = Date.now(); put_('st_' + did, stt); }
    if (q.apps && q.apps.length) put_('apps_' + did, fit_(q.apps, 8500));
    if (q.events && q.events.length) childEvents_(fam, did, x.child, q.events, pol);
    dailyReport_(fam);
    if (q.requestId) {
      var r = get_('req_' + q.requestId);
      if (r && r.fid === fam.id && r.did === q.deviceId) {
        var st = r.status;
        if (st === 'pending' && Date.now() - r.created > REQUEST_TTL) st = 'expired';
        res.request = { id: r.id, status: st, minutes: r.minutes };
      }
    }
    return res;
  },

  /** Parent phone: open requests and children. */
  parentState: function (q) {
    var fam = parent_(q);
    var reqs = [];
    (fam.open || []).forEach(function (rid) {
      var r = get_('req_' + rid);
      if (r && r.status === 'pending' && Date.now() - r.created < REQUEST_TTL) reqs.push({ id: r.id, childName: r.childName, minutes: r.minutes, reason: r.reason, created: r.created });
    });
    var kids = Object.keys(fam.children).map(function (k) {
      return { id: k, name: fam.children[k].name, seen: seenAt_(k), status: get_('st_' + k), policy: get_('pol_' + k),
        events: (get_('ev_' + k) || []).slice(-10), joined: fam.children[k].joined };
    });
    return { ok: true, requests: reqs, children: kids, emailHint: hint_(fam.email), parentName: fam.parentName, serverVersion: VERSION, now: Date.now() };
  },

  /** Parent phone: approve / deny inside the app. */
  decide: function (q) {
    var fam = parent_(q);
    var r = get_('req_' + s_(q.requestId, 64));
    if (!r || r.fid !== fam.id) return { error: 'not_found' };
    if (r.status !== 'pending') return { ok: true, status: r.status };
    r.status = q.approve ? 'approved' : 'denied'; r.decidedAt = Date.now();
    if (q.approve && q.minutes) r.minutes = Math.max(5, Math.min(240, parseInt(q.minutes, 10) || r.minutes));
    put_('req_' + r.id, r);
    return { ok: true, status: r.status };
  },

  /** Parent phone: save the rules for one child. The child's phone picks them up on its next sync (about a minute). */
  setPolicy: function (q) {
    var fam = parent_(q), did = s_(q.deviceId, 64);
    if (!fam.children[did]) return { error: 'not_found' };
    var pol = q.policy && typeof q.policy === 'object' ? q.policy : {};
    pol.version = Math.max(Date.now(), ((get_('pol_' + did) || {}).version || 0) + 1);
    var txt = JSON.stringify(pol);
    if (txt.length > 8500) return { error: 'too_big' };
    put_('pol_' + did, pol);
    return { ok: true, version: pol.version };
  },

  /** Parent phone: the apps on a child's phone (for choosing what to block). */
  childApps: function (q) {
    var fam = parent_(q), did = s_(q.deviceId, 64);
    if (!fam.children[did]) return { error: 'not_found' };
    return { ok: true, apps: get_('apps_' + did) || [] };
  },

  clearEvents: function (q) {
    var fam = parent_(q), did = s_(q.deviceId, 64);
    if (!fam.children[did]) return { error: 'not_found' };
    put_('ev_' + did, null);
    return { ok: true };
  },

  setBackup: function (q) {
    var fam = parent_(q);
    fam.backup = q.backup || null; put_('fam_' + fam.id, fam);
    return { ok: true };
  },

  removeChild: function (q) {
    var fam = parent_(q);
    var did = s_(q.deviceId, 64);
    delete fam.children[did]; put_('fam_' + fam.id, fam);
    ['pol_', 'st_', 'apps_', 'ev_'].forEach(function (p) { put_(p + did, null); });
    return { ok: true };
  },

  /** Child phone: "forgot the password" – a code goes to the parent's email. */
  childRecoverySend: function (q) {
    var x = child_(q), fam = x.fam;
    var code = String(100000 + Math.floor(Math.random() * 900000));
    put_('rec_' + fam.id + '_' + q.deviceId, { h: h_(code), exp: Date.now() + RECOVERY_TTL, tries: 0 });
    mail_(fam, '🔑 קוד שחרור למיקוד: ' + code,
      '<p>מישהו לחץ "שכחתי את הסיסמה" בטלפון של <b>' + esc_(x.child.name) + '</b>.</p>' +
      '<p style="font-size:28px;letter-spacing:4px"><b>' + code + '</b></p>' +
      '<p>מקלידים את הקוד בטלפון של הילד. הוא פותח את ההגדרות של מיקוד ל-15 דקות, בתוקף לחצי שעה.</p>' +
      '<p style="color:#666">אם זה לא אתה – פשוט התעלם מהמייל.</p>');
    return { ok: true, emailHint: hint_(fam.email) };
  },

  childRecoveryVerify: function (q) {
    var x = child_(q), fam = x.fam;
    var k = 'rec_' + fam.id + '_' + q.deviceId, rec = get_(k);
    if (!rec || Date.now() > rec.exp || rec.tries >= 5) return { error: 'expired' };
    if (h_(s_(q.code, 6)) !== rec.h) { rec.tries++; put_(k, rec); return { error: 'wrong' }; }
    put_(k, null);
    return { ok: true };
  },

  /** New / reset parent phone: prove the recovery email, get a new parent key (the old one stops working). */
  restoreSend: function (q) {
    var e = get_('email_' + h_(cleanEmail_(q.email)));
    if (!e) return { ok: true }; // don't reveal which emails exist
    var fam = get_('fam_' + e.fid);
    var code = String(100000 + Math.floor(Math.random() * 900000));
    put_('restore_' + fam.id, { h: h_(code), exp: Date.now() + RECOVERY_TTL, tries: 0 });
    mail_(fam, '🔑 קוד לשחזור ההורה במיקוד: ' + code,
      '<p>ביקשת להחזיר את הניהול של המשפחה לטלפון חדש.</p><p style="font-size:28px;letter-spacing:4px"><b>' + code + '</b></p>' +
      '<p>הקוד בתוקף לחצי שעה. אחרי השחזור הטלפון הקודם כבר לא יוכל לאשר בקשות.</p>');
    return { ok: true };
  },

  restoreVerify: function (q) {
    var e = get_('email_' + h_(cleanEmail_(q.email)));
    if (!e) return { error: 'wrong' };
    var fam = get_('fam_' + e.fid), k = 'restore_' + fam.id, rec = get_(k);
    if (!rec || Date.now() > rec.exp || rec.tries >= 5) return { error: 'expired' };
    if (h_(s_(q.code, 6)) !== rec.h) { rec.tries++; put_(k, rec); return { error: 'wrong' }; }
    put_(k, null);
    var pkey = id_() + id_();
    fam.parentKeyHash = h_(pkey); put_('fam_' + fam.id, fam);
    return { ok: true, familyId: fam.id, parentKey: pkey, parentName: fam.parentName, backupSet: !!fam.backup };
  },
};

// ------------------------------------------------------------------ helpers

function parent_(q) {
  var fam = get_('fam_' + s_(q.familyId, 64));
  if (!fam || fam.parentKeyHash !== h_(String(q.parentKey || ''))) throw new Error('auth');
  return fam;
}
function child_(q) {
  var fam = get_('fam_' + s_(q.familyId, 64));
  var ch = fam && fam.children[s_(q.deviceId, 64)];
  if (!ch || ch.keyHash !== h_(String(q.deviceKey || ''))) throw new Error('auth');
  return { fam: fam, child: ch };
}
function seen_(did) {
  try { CacheService.getScriptCache().put('seen_' + did, String(Date.now()), 21600); } catch (x) {}
  var k = 'seen_' + did, last = Number(P.getProperty(k) || 0);
  if (Date.now() - last > 10 * 60 * 1000) P.setProperty(k, String(Date.now())); // durable copy, rarely written
}
function seenAt_(did) {
  var c = null;
  try { c = CacheService.getScriptCache().get('seen_' + did); } catch (x) {}
  return Math.max(Number(c || 0), Number(P.getProperty('seen_' + did) || 0)) || null;
}
/** Keeps whole entries of a list while its JSON fits in n characters. */
function fit_(list, n) {
  var out = [], len = 2;
  for (var i = 0; i < list.length; i++) { var t = JSON.stringify(list[i]).length + 1; if (len + t > n) break; out.push(list[i]); len += t; }
  return out;
}
function childEvents_(fam, did, ch, events, pol) {
  var list = get_('ev_' + did) || [], fresh = [];
  events.slice(0, 20).forEach(function (e) {
    var type = s_(e && e.type, 30); if (!EVENT_NAMES[type]) return;
    var ev = { type: type, at: Number(e.at) || Date.now() }; list.push(ev); fresh.push(ev);
  });
  put_('ev_' + did, list.slice(-30));
  if (!fresh.length || (pol && pol.tamperAlerts === false)) return;
  var k = 'alert_' + did, last = Number(P.getProperty(k) || 0);
  if (Date.now() - last < ALERT_GAP) return;
  P.setProperty(k, String(Date.now()));
  var lines = fresh.map(function (e) { return '<li>' + Utilities.formatDate(new Date(e.at), TZ, 'HH:mm') + ' – ' + EVENT_NAMES[e.type] + '</li>'; }).join('');
  try {
    mail_(fam, '⚠️ מיקוד: ' + ch.name + ' – ' + EVENT_NAMES[fresh[0].type],
      '<p>בטלפון של <b>' + esc_(ch.name) + '</b>:</p><ul>' + lines + '</ul><p>מיקוד חסם את הניסיון. אפשר לראות הכול בלשונית "מצב הורה".</p>');
  } catch (x) {}
}
/** Once a day after 20:00: an email with each child's screen time (only if some child has the report on). */
function dailyReport_(fam) {
  var now = new Date(), today = Utilities.formatDate(now, TZ, 'yyyy-MM-dd');
  if (Number(Utilities.formatDate(now, TZ, 'H')) < REPORT_HOUR || fam.lastReport === today) return;
  var rows = [];
  Object.keys(fam.children).forEach(function (k) {
    var pol = get_('pol_' + k); if (!pol || pol.dailyReport === false) return;
    var st = get_('st_' + k) || {};
    var top = (st.top || []).map(function (t) { return esc_(t.n) + ' – ' + mins_(t.m); }).join('<br>');
    rows.push('<h3 style="margin:16px 0 4px">' + esc_(fam.children[k].name) + '</h3>' +
      '<p>זמן מסך היום: <b>' + mins_(st.scr || 0) + '</b>' + (st.blocks ? ' · חסימות: ' + st.blocks : '') + '</p>' +
      (top ? '<p style="color:#444">' + top + '</p>' : ''));
  });
  fam.lastReport = today; put_('fam_' + fam.id, fam);
  if (!rows.length) return;
  try { mail_(fam, '📊 מיקוד – הדוח של היום', rows.join('') + '<p style="color:#666">אפשר לכבות את הדוח בלשונית "מצב הורה".</p>'); } catch (x) {}
}
function mins_(m) { m = Math.round(Number(m) || 0); return m >= 60 ? Math.floor(m / 60) + ' ש׳ ' + (m % 60) + ' ד׳' : m + ' דק׳'; }
function liveCode_(code) { var c = get_('code_' + code); return c && Date.now() < c.exp ? c : null; }
function mail_(fam, subject, html) {
  var now = Date.now();
  fam.mails = (fam.mails || []).filter(function (t) { return now - t < 3600000; });
  if (fam.mails.length >= MAX_EMAILS_PER_HOUR) throw new Error('too_many_emails');
  fam.mails.push(now); put_('fam_' + fam.id, fam);
  MailApp.sendEmail({ to: fam.email, subject: subject, name: 'מיקוד',
    htmlBody: '<div dir="rtl" style="font-family:Arial,sans-serif;font-size:16px;line-height:1.5">' + html + '</div>' });
}
function btn_(href, text, color) {
  return '<a href="' + href + '" style="display:inline-block;padding:12px 22px;border-radius:10px;background:' + color +
    ';color:#fff;text-decoration:none;font-weight:bold">' + text + '</a>';
}
function cleanEmail_(e) {
  e = String(e || '').trim().toLowerCase();
  if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(e)) throw new Error('bad_email');
  return e;
}
function hint_(e) { var p = String(e).split('@'); return p[0].slice(0, 2) + '•••@' + p[1]; }
function s_(v, n) { return String(v == null ? '' : v).replace(/[\r\n]+/g, ' ').trim().slice(0, n); }
function esc_(v) { return String(v).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;'); }
function id_() { return Utilities.getUuid().replace(/-/g, ''); }
function h_(s) {
  return Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, String(s), Utilities.Charset.UTF_8)
    .map(function (b) { return ('0' + (b & 255).toString(16)).slice(-2); }).join('');
}
function get_(k) { var v = P.getProperty(k); return v ? JSON.parse(v) : null; }
function put_(k, o) { if (o == null) P.deleteProperty(k); else P.setProperty(k, JSON.stringify(o)); }
function json_(o) { return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON); }

var PAGE = '<!doctype html><html dir="rtl"><head><base target="_top"><style>' +
  'body{font-family:Arial,sans-serif;max-width:480px;margin:40px auto;padding:0 16px;font-size:18px;line-height:1.5}' +
  'button{font-size:20px;padding:14px 26px;border:0;border-radius:12px;color:#fff;cursor:pointer}</style></head><body>' +
  '<? if (!r) { ?><p>הבקשה לא נמצאה.</p>' +
  '<? } else if (expired) { ?><p>הבקשה פגה (עברה יותר משעה).</p>' +
  '<? } else if (r.status !== "pending") { ?><p>כבר החלטת על הבקשה הזו.</p>' +
  '<? } else { ?>' +
  '<p><b><?= r.childName ?></b> מבקש/ת <b><?= r.minutes ?> דקות</b> חופש מהחסימה.</p>' +
  '<? if (r.reason) { ?><p>הסיבה: <?= r.reason ?></p><? } ?>' +
  '<p id="m"><button id="b" data-r="<?= rid ?>" data-t="<?= tok ?>" data-a="<?= a ?>" style="background:<?= a === "approve" ? "#1f7a5c" : "#b3261e" ?>" onclick="go()">' +
  '<?= a === "approve" ? "✅ כן, לאשר" : "❌ לדחות" ?></button></p>' +
  '<script>function go(){var b=document.getElementById("b");b.disabled=true;google.script.run.withSuccessHandler(function(t){document.getElementById("m").textContent=t})' +
  '.decideFromEmail(b.dataset.r,b.dataset.t,b.dataset.a)}</script>' +
  '<? } ?></body></html>';
