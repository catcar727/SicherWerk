/* SicherWerk – Aufbau wie WetterWerk / Tourwerk / MuskelWerk / FunkStille */
'use strict';
const N = window.N || null, U = window.U || null; // U gibt es nur in der Direkt-Fassung (Selbst-Update, Umzugshinweis)
const $ = s => document.querySelector(s), $$ = s => [...document.querySelectorAll(s)];
const esc = t => String(t == null ? '' : t).replace(/[&<>"]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;'}[c]));
const VER = N ? N.version() : '1.0';
const UPD_REPO = 'catcar727/SicherWerk';
const LS = {
  get(k, d) { try { const v = localStorage.getItem('sw_' + k); return v == null ? d : JSON.parse(v); } catch (e) { return d; } },
  set(k, v) { try { localStorage.setItem('sw_' + k, JSON.stringify(v)); } catch (e) {} }
};
const app = Object.assign({autoUpdate: true}, LS.get('app', {}));
const saveApp = () => LS.set('app', app);
let toastT;
function toast(t) { const e = $('#toast'); e.textContent = t; e.classList.add('show'); clearTimeout(toastT); toastT = setTimeout(() => e.classList.remove('show'), 2600); }
$$('.vlabel').forEach(e => e.textContent = VER);

const fmtB = b => b < 1048576 ? Math.max(0, Math.round(b / 1024)) + ' KB' : b < 1073741824 ? (b / 1048576).toFixed(1).replace('.', ',') + ' MB' : (b / 1073741824).toFixed(2).replace('.', ',') + ' GB';
const fmtT = ms => {
  if (!ms) return 'noch nie';
  const d = new Date(+ms), t = d.toLocaleTimeString('de-DE', {hour: '2-digit', minute: '2-digit'});
  const today = new Date(); today.setHours(0, 0, 0, 0);
  const y = new Date(today - 864e5);
  if (d >= today) return 'heute ' + t;
  if (d >= y) return 'gestern ' + t;
  return d.toLocaleDateString('de-DE', {day: '2-digit', month: '2-digit'}) + ' ' + t;
};
const J = (s, d) => { try { return JSON.parse(s); } catch (e) { return d; } };

/* ---------- Zustand ---------- */
let cfg = {host: '', share: '', base: '', user: '', pass: '', auto: true, charge: true, initial: true, icon: true, configured: false};
let st = {}, scanRes = null, view = 'home';
function loadCfg() { if (N) cfg = Object.assign(cfg, J(N.cfg(), {})); }
function loadStatus() { st = N ? J(N.status(), {}) : {}; }
function saveCfg() { srv = null; srvAt = 0; if (N) { N.setCfg(JSON.stringify(cfg)); cfg.configured = !!(cfg.host.trim() && cfg.share.trim()); } }

/* ---------- Boxi ---------- */
const TIPS = [
  'Ich sichere nur im Heim-WLAN – unterwegs bleibt dein Datenvolumen unberührt.',
  'Aufgeräumt wird nie von selbst. Erst prüfe ich auf dem Server, dann fragst du Android.',
  'Mit „Nur beim Laden“ bleibt der Akku unbelastet.',
  'Die Ordner heißen auf dem Server wie auf deinem Handy.',
  'Screenshots musst du nicht sichern – schalte den Ordner einfach ab.',
  'Dein Server, deine Fotos. Keine Cloud dazwischen.',
  'Ist eine Datei schon auf dem Server, überspringe ich sie.'
];
function renderHero(msg) {
  const f = $('#boxi');
  f.classList.remove('happy', 'sleepy');
  let t, s, mouth = 'M52 83q8 5 16 0';
  if (!cfg.configured) { f.classList.add('sleepy'); t = 'Noch nicht eingerichtet'; s = 'Trage in den Einstellungen deinen Server ein.'; mouth = 'M55 84h10'; }
  else if (st.running) { f.classList.add('happy'); t = 'Sichere …'; s = st.phase === 'sichere' ? (st.done + 1 > st.total ? st.total : st.done + 1) + ' von ' + st.total : (st.phase || 'Einen Moment'); mouth = 'M49 80q11 10 22 0'; }
  else if (scanRes && scanRes.pending === 0) { f.classList.add('happy'); t = 'Alles gesichert'; s = 'Zuletzt: ' + fmtT(st.lastOk); mouth = 'M49 80q11 10 22 0'; }
  else if (scanRes) { t = scanRes.pending + (scanRes.pending === 1 ? ' Datei offen' : ' Dateien offen'); s = cfg.auto ? 'Läuft von selbst, sobald du im Heim-WLAN lädst.' : 'Automatik ist aus. Tippe auf „Jetzt sichern“.'; }
  else { t = 'Einen Moment …'; s = ''; }
  $('#sayT').textContent = t; $('#sayS').textContent = s;
  $('#mouth').setAttribute('d', mouth);
  if (msg !== undefined) $('#bubble').textContent = msg;
}
$('#boxi').addEventListener('click', () => {
  const f = $('#boxi'); f.classList.remove('poke'); void f.getBoundingClientRect(); f.classList.add('poke');
  $('#bubble').textContent = TIPS[Math.floor(Math.random() * TIPS.length)];
});

/* ---------- Sicherung ---------- */
const fmtSpeed = b => b >= 1048576 ? (b / 1048576).toFixed(1).replace('.', ',') + ' MB/s' : Math.round(b / 1024) + ' KB/s';
function etaTxt(st) {
  const left = (st.totalBytes || 0) - (st.bytes || 0) - (st.curDone || 0);
  if (left <= 0 || !st.speed) return '';
  const s = Math.round(left / st.speed);
  return ' · noch ' + (s < 90 ? s + ' Sek.' : s < 5400 ? 'ca. ' + Math.round(s / 60) + ' Min.' : 'ca. ' + (s / 3600).toFixed(1).replace('.', ',') + ' Std.');
}
function renderHome() {
  loadStatus();
  renderHero();
  if (N && !lanAsked && LS.get('permAsked', false)) { lanAsked = true; try { if (J(N.perms(), {}).lan === false) N.askAll(); } catch (e) {} }
  const run = !!st.running;
  const pend = scanRes ? scanRes.pending : null;
  $('#bigstat').innerHTML = `<div>${st.doneTotal || 0}<small>gesichert</small></div><div>${pend == null ? '…' : pend}<small>offen</small></div>` +
    (scanRes && scanRes.pending ? `<div>${fmtB(scanRes.bytes)}<small>Datenmenge offen</small></div>` : '');
  $('#prog').hidden = !run;
  if (run) {
    const pc = st.total ? Math.round(100 * (st.done + (st.curSize ? Math.min(1, st.curDone / st.curSize) : 0)) / st.total) : 0;
    $('#progFill').style.width = Math.min(100, pc) + '%';
    $('#progCnt').textContent = st.phase === 'sichere' ? `${st.done} von ${st.total} · ${fmtB(st.bytes)} übertragen` : (st.phase || '');
    $('#progSpeed').textContent = st.phase === 'sichere' && st.speed > 0 ? fmtSpeed(st.speed) + etaTxt(st) : '';
    const fpc = st.curSize ? Math.min(100, Math.floor(100 * st.curDone / st.curSize)) : 0;
    $('#progCur').textContent = st.cur ? st.cur + ' · ' + fpc + ' %' : '';
  }
  $('#detBtn').hidden = !(st.rows > 0);
  $('#detBtn').textContent = run ? 'Details ansehen ›' : 'Details zur letzten Sicherung ›';
  const b = $('#goBtn');
  b.textContent = run ? 'Anhalten' : 'Jetzt sichern';
  b.classList.toggle('solid', !run);
  if (cfg.configured && N && Date.now() - srvAt > 15000) { srvAt = Date.now(); N.checkServer(); }
  const chips = [];
  chips.push([cfg.configured && srv === true, !cfg.configured ? 'Server fehlt' : srv === null ? 'Server wird geprüft …' : srv ? 'Server erreichbar' : 'Server nicht erreichbar']);
  chips.push([!!st.wifi, st.wifi ? 'WLAN' : 'Kein WLAN']);
  chips.push([cfg.auto, 'Automatik ' + (cfg.auto ? 'an' : 'aus')]);
  if (cfg.auto && cfg.charge) chips.push([!!st.charging, st.charging ? 'Lädt' : 'Lädt nicht']);
  const ch = chips.map(c => `<span class="chip ${c[0] ? 'ok' : ''}">${c[1]}</span>`).join('');
  if ($('#cond').dataset.h !== ch) { $('#cond').dataset.h = ch; $('#cond').innerHTML = ch; }
  let li = st.lastMsg ? esc(st.lastMsg) : 'Noch keine Sicherung gelaufen.';
  if (st.lastOk) li = 'Letzte erfolgreiche Sicherung: ' + fmtT(st.lastOk) + '<br>' + (st.lastMsg && st.lastMsg !== 'Alles gesichert' ? esc(st.lastMsg) : '');
  $('#lastInfo').innerHTML = li;
}
let wasRunning = false, srv = null, srvAt = 0, lanAsked = false;
window.onServer = ok => { srv = !!ok; if (view === 'home') renderHome(); };
setInterval(() => { if (view === 'home' && !document.hidden) renderHome(); }, 15000);
window.onProgress = () => {
  if (!N) return;
  if (detailOpen()) renderDetails();
  const r = !!J(N.status(), {}).running;
  if (view === 'home') renderHome();
  if (wasRunning && !r) { N.scan(); if (view === 'clean') cleanPrep(); }
  wasRunning = r;
};
window.onScan = r => { scanRes = r; if (view === 'home') renderHome(); };
$('#goBtn').addEventListener('click', () => {
  if (!N) return toast('Läuft nur auf dem Handy');
  loadStatus();
  if (st.running) { N.stopBackup(); return toast('Wird angehalten …'); }
  if (!cfg.configured) { toast('Bitte zuerst den Server eintragen'); return show('set'); }
  const p = J(N.perms(), {});
  if (!p.media) { toast('Bitte erst den Zugriff auf Fotos erlauben'); return N.askAll(); }
  const r = N.startBackup();
  if (r !== 'ok' && r !== 'läuft') toast(r);
  else setTimeout(() => { wasRunning = true; renderHome(); }, 400);
});

/* ---------- Details je Datei ---------- */
const detailOpen = () => !$('#sheet').hidden && $('#sheetTitle').textContent === 'Details';
function dRow(n, size, pc, cls, meta) {
  return `<div class="drow ${cls || ''}"><div class="n">${esc(n)}</div><div class="pc">${pc} %</div>` +
    (meta ? `<div class="m">${meta}</div>` : '') + `<div class="b"><i style="width:${pc}%"></i></div></div>`;
}
function renderDetails() {
  const d = N ? J(N.details(), {}) : {};
  let h = '';
  if (!d.total) { h = '<div class="empty">Noch nichts gesichert in dieser Sitzung.</div>'; }
  else {
    h += `<div class="dsum"><span>${d.nDone + d.nSkip} von ${d.total} fertig</span><span>${d.nQueue} warten</span>${d.running && d.speed > 0 ? `<span>${fmtSpeed(d.speed)}</span>` : ''}${d.nFail ? `<span style="color:var(--red)">${d.nFail} Fehler</span>` : ''}</div>`;
    if (d.cur) {
      const pc = d.cur.size ? Math.min(100, Math.floor(100 * d.cur.done / d.cur.size)) : 0;
      h += '<div class="dsec">Gerade</div>' + dRow(d.cur.name, d.cur.size, pc, 'act', fmtB(d.cur.done) + ' von ' + fmtB(d.cur.size));
    }
    if (d.fail && d.fail.length) h += '<div class="dsec">Fehler</div>' + d.fail.map(f => dRow(f.name, f.size, 0, 'bad', fmtB(f.size) + ' · wird beim nächsten Lauf erneut versucht')).join('');
    if (d.queue && d.queue.length) h += '<div class="dsec">Als Nächstes</div>' + d.queue.map(f => dRow(f.name, f.size, 0, '', fmtB(f.size))).join('') + (d.nQueue > d.queue.length ? `<div class="dmore">… und ${d.nQueue - d.queue.length} weitere</div>` : '');
    if (d.done && d.done.length) h += '<div class="dsec">Erledigt</div>' + d.done.map(f => dRow(f.name, f.size, 100, 'ok', fmtB(f.size) + (f.skip ? ' · lag schon auf dem Server' : ''))).join('') + ((d.nDone + d.nSkip) > d.done.length ? `<div class="dmore">… und ${d.nDone + d.nSkip - d.done.length} weitere</div>` : '');
  }
  const b = $('#sheetBody');
  if (b.dataset.h !== h) { b.dataset.h = h; b.innerHTML = h; }
}
$('#detBtn').addEventListener('click', () => {
  $('#sheetTitle').textContent = 'Details'; $('#sheetBody').dataset.h = ''; $('#sheet').hidden = false; renderDetails();
});

/* ---------- Ordner ---------- */
let foldData = [], foldTree = {}, foldOpen = new Set();
function foldRows(nd, depth) {
  return Object.values(nd.kids).sort((x, y) => x.name.localeCompare(y.name, 'de', {numeric: true, sensitivity: 'base'})).map(c => {
    const kids = Object.keys(c.kids).length, open = foldOpen.has(c.key);
    const on = c.ids.filter(i => foldData.find(f => f.id === i).on).length;
    const sub = (kids ? c.ids.length + ' Ordner · ' : '') + c.n + (c.n === 1 ? ' Datei' : ' Dateien');
    return `<div class="fold" data-k="${esc(c.key)}" style="padding-left:${depth * 18}px">` +
      `<button class="arr ${kids ? '' : 'no'}" data-open="1" aria-label="Aufklappen">${kids ? (open ? '▾' : '▸') : ''}</button>` +
      `<div class="l"><div class="n">${esc(c.name)}</div><div class="p">${sub}</div></div>` +
      `<label class="sw"><input type="checkbox" ${on === c.ids.length ? 'checked' : ''} ${on && on < c.ids.length ? 'data-part="1"' : ''}><span></span></label></div>` +
      (kids && open ? foldRows(c, depth + 1) : '');
  }).join('');
}
function drawFolders() {
  $('#foldList').innerHTML = foldRows(buildTree(foldData, foldTree = {}), 0);
  $$('#foldList input[data-part]').forEach(i => { i.indeterminate = true; i.parentElement.classList.add('part'); });
}
function renderFolders() {
  foldData = (N ? J(N.folders(), []) : []).map(f => Object.assign({never: false}, f));
  if (!foldData.length) { $('#foldList').innerHTML = '<div class="empty">' + (N && !J(N.perms(), {}).media ? 'Erlaube zuerst den Zugriff auf Fotos und Videos (Einstellungen).' : 'Keine Fotos oder Videos gefunden.') + '</div>'; return; }
  drawFolders();
}
$('#foldList').addEventListener('click', e => {
  const r = e.target.closest('.fold'); if (!r || !e.target.closest('[data-open]')) return;
  const nd = foldTree[r.dataset.k]; if (!nd || !Object.keys(nd.kids).length) return;
  foldOpen.has(nd.key) ? foldOpen.delete(nd.key) : foldOpen.add(nd.key);
  drawFolders();
});
$('#foldList').addEventListener('change', e => {
  const r = e.target.closest('.fold'); if (!r) return;
  const nd = foldTree[r.dataset.k]; if (!nd) return;
  const on = e.target.checked;
  N && N.setFolders(JSON.stringify(nd.ids), on);
  foldData.forEach(f => { if (nd.ids.includes(f.id)) f.on = on; });
  drawFolders();
  scanRes = null; N && N.scan();
});

/* ---------- Aufräumen ---------- */
const AGES = [['d30', 'Älter als 30 Tage'], ['d90', 'Älter als 90 Tage'], ['d365', 'Älter als 1 Jahr'], ['all', 'Alle gesicherten'], ['custom', 'Eigener Zeitraum']];
let cleanMode = 'd90', cleanInfo = null, cleanSel = null, cleanIds = [];
function renderAges() {
  $('#cleanAge').innerHTML = AGES.map(a => `<button class="chip ${cleanMode === a[0] ? 'on' : ''}" data-d="${a[0]}">${a[1]}</button>`).join('');
  $('#cleanCustom').hidden = cleanMode !== 'custom';
}
function cleanFilter() {
  const DAY = 86400000, MAX = 4102444800000;
  let from = 0, to = MAX;
  if (cleanMode[0] === 'd') to = Date.now() - (+cleanMode.slice(1)) * DAY;
  else if (cleanMode === 'custom') {
    const f = $('#cFrom').value, t = $('#cTo').value;
    if (f) from = new Date(f + 'T00:00:00').getTime();
    if (t) to = new Date(t + 'T23:59:59.999').getTime();
  }
  return {from, to, folders: cleanSel ? [...cleanSel] : null};
}
const fmtD = ms => new Date(ms).toLocaleDateString('de-DE');
function cleanSummary() {
  const f = cleanFilter();
  let z = cleanMode === 'all' ? 'alle gesicherten' : cleanMode[0] === 'd' ? 'älter als ' + (cleanMode === 'd365' ? '1 Jahr' : cleanMode.slice(1) + ' Tage') :
    (f.from ? 'ab ' + fmtD(f.from) : 'ohne Startdatum') + (f.to < 4e12 ? ' bis ' + fmtD(f.to) : '');
  return z + (f.folders ? ', ' + f.folders.length + ' von ' + cleanIds.length + ' Ordnern' : ', alle Ordner');
}
function cleanPrep() {
  renderAges(); cleanInfo = null;
  $('#cleanStat').innerHTML = '<div>…<small>Dateien</small></div>';
  $('#cleanBtn').disabled = true;
  if (N) N.cleanPrep(JSON.stringify(cleanFilter()));
}
let cleanOpen = new Set(), cleanTree = {};
function buildTree(fl, tbl) {
  tbl = tbl || (cleanTree = {}); const root = {key: '', kids: {}, ids: [], n: 0, b: 0}; tbl[''] = root;
  fl.forEach(f => {
    let segs = String(f.path || '').split('/').filter(Boolean);
    if (!segs.length) segs = [f.name || 'Ohne Ordner'];
    let nd = root;
    segs.forEach(sg => {
      const k = nd.key + '/' + sg;
      nd = nd.kids[sg] || (nd.kids[sg] = tbl[k] = {key: k, name: sg, kids: {}, ids: [], n: 0, b: 0, nev: 0});
      nd.ids.push(f.id); nd.n += f.n || 0; nd.b += f.b || 0; if (f.never) nd.nev++;
    });
  });
  return root;
}
function nodeRows(nd, depth) {
  return Object.values(nd.kids).sort((x, y) => x.name.localeCompare(y.name, 'de', {numeric: true, sensitivity: 'base'})).map(c => {
    const kids = Object.keys(c.kids).length, open = cleanOpen.has(c.key), all = c.nev === c.ids.length;
    const sel = c.ids.filter(i => !cleanInfo.folders.find(f => f.id === i).never);
    const on = sel.filter(i => !cleanSel || cleanSel.has(i)).length;
    const sub = all ? 'Wird nie aufgeräumt' : (kids ? c.ids.length + ' Ordner · ' : '') + (c.n ? c.n + (c.n === 1 ? ' Datei' : ' Dateien') + ' · ' + fmtB(c.b) : 'nichts Gesichertes im Zeitraum');
    return `<div class="fold ${all ? 'prot' : c.n ? '' : 'none'}" data-k="${esc(c.key)}" style="padding-left:${depth * 18}px">` +
      `<button class="arr ${kids ? '' : 'no'}" data-open="1" aria-label="Aufklappen">${kids ? (open ? '▾' : '▸') : ''}</button>` +
      `<div class="l"><div class="n">${esc(c.name)}</div><div class="p">${sub}</div><button class="mini ${all ? 'on' : ''}" data-lock="1">${all ? '✓ Nie aufräumen' : 'Nie aufräumen'}</button></div>` +
      `<label class="sw"><input type="checkbox" ${all || !sel.length ? 'disabled' : ''} ${sel.length && on === sel.length ? 'checked' : ''} ${on && on < sel.length ? 'data-part="1"' : ''}><span></span></label></div>` +
      (kids && open ? nodeRows(c, depth + 1) : '');
  }).join('');
}
function renderCleanTree() {
  const fl = cleanInfo.folders || [];
  $('#cleanFold').innerHTML = fl.length ? nodeRows(buildTree(fl), 0) : '<div class="empty">Keine Ordner mit Fotos oder Videos gefunden. Erlaube zuerst den Zugriff auf Fotos.</div>';
  $$('#cleanFold input[data-part]').forEach(i => { i.indeterminate = true; i.parentElement.classList.add('part'); });
}
window.onCleanPrep = r => {
  cleanInfo = r;
  cleanIds = (r.folders || []).filter(f => !f.never).map(f => f.id);
  if (cleanSel) { cleanSel = new Set([...cleanSel].filter(i => cleanIds.includes(i))); }
  renderCleanTree();
  $('#cleanStat').innerHTML = `<div>${r.count}<small>${r.count === 1 ? 'Datei' : 'Dateien'} gesichert</small></div><div>${fmtB(r.bytes)}<small>wären frei</small></div>`;
  $('#cleanBtn').disabled = !r.count;
};
$('#cleanAge').addEventListener('click', e => {
  const b = e.target.closest('[data-d]'); if (!b) return;
  cleanMode = b.dataset.d; $('#cleanMsg').textContent = ''; cleanPrep();
});
['cFrom', 'cTo'].forEach(id => $('#' + id).addEventListener('change', () => { $('#cleanMsg').textContent = ''; cleanPrep(); }));
$('#cleanFold').addEventListener('click', e => {
  const row = e.target.closest('.fold'); if (!row) return;
  const nd = cleanTree[row.dataset.k]; if (!nd) return;
  if (e.target.closest('[data-open]')) {
    if (!Object.keys(nd.kids).length) return;
    cleanOpen.has(nd.key) ? cleanOpen.delete(nd.key) : cleanOpen.add(nd.key);
    renderCleanTree(); return;
  }
  if (!e.target.closest('[data-lock]')) return;
  const cur = new Set((cleanInfo.folders || []).filter(f => f.never).map(f => f.id));
  const all = nd.ids.every(i => cur.has(i));
  nd.ids.forEach(i => all ? cur.delete(i) : (cur.add(i), cleanSel && cleanSel.delete(i)));
  N && N.setNoClean(JSON.stringify([...cur]));
  $('#cleanMsg').textContent = ''; cleanPrep();
});
$('#cleanFold').addEventListener('change', e => {
  const row = e.target.closest('.fold'); if (!row) return;
  const nd = cleanTree[row.dataset.k]; if (!nd) return;
  if (!cleanSel) cleanSel = new Set(cleanIds);
  const never = new Set((cleanInfo.folders || []).filter(f => f.never).map(f => f.id));
  nd.ids.filter(i => !never.has(i)).forEach(i => e.target.checked ? cleanSel.add(i) : cleanSel.delete(i));
  if (cleanSel.size === cleanIds.length) cleanSel = null;
  $('#cleanMsg').textContent = ''; cleanPrep();
});
$('#cleanAll').addEventListener('click', () => { cleanSel = cleanSel ? null : new Set(); $('#cleanMsg').textContent = ''; cleanPrep(); });
$('#cleanBtn').addEventListener('click', () => {
  if (!cleanInfo || !cleanInfo.count) return;
  ask('Platz freigeben?', `Auswahl: ${cleanSummary()}. Bis zu 300 Dateien (von ${cleanInfo.count}) werden zuerst auf dem Server geprüft. Nur was dort vollständig liegt, wird zum Löschen vorgeschlagen. Danach fragt Android dich noch einmal, bevor etwas vom Handy verschwindet.`, 'Prüfen und weiter', () => {
    $('#cleanMsg').className = 'testmsg'; $('#cleanMsg').textContent = 'Prüfe auf dem Server …';
    $('#cleanBtn').disabled = true;
    N.cleanRun(JSON.stringify(cleanFilter()));
  });
});
window.onCleanVerified = r => {
  const m = $('#cleanMsg'); m.className = 'testmsg';
  if (!r.count) { m.classList.add('bad'); m.textContent = 'Nichts gelöscht: ' + (r.skipped ? r.skipped + ' Dateien konnten auf dem Server nicht bestätigt werden.' : 'keine passenden Dateien.'); cleanPrep(); return; }
  m.textContent = r.count + ' Dateien bestätigt' + (r.skipped ? ' (' + r.skipped + ' nicht auf dem Server gefunden – bleiben auf dem Handy)' : '') + '. Android fragt gleich nach der Erlaubnis.';
};
window.onCleanDone = (ok, n, b) => {
  const m = $('#cleanMsg'); m.className = 'testmsg ' + (ok ? 'ok' : '');
  m.textContent = ok ? n + ' Dateien gelöscht – ' + fmtB(b) + ' frei.' : 'Abgebrochen. Es wurde nichts gelöscht.';
  if (ok) { renderHero('Platz geschafft: ' + fmtB(b) + ' frei.'); N && N.scan(); }
  cleanPrep();
};
window.onCleanError = msg => { const m = $('#cleanMsg'); m.className = 'testmsg bad'; m.textContent = 'Nicht möglich: ' + msg; cleanPrep(); };

/* ---------- Navigation ---------- */
function show(v) {
  if (v === 'fb') return openFeedback();
  view = v;
  $$('.view').forEach(x => x.classList.toggle('active', x.id === 'v-' + v));
  $$('#nav button').forEach(b => b.classList.toggle('on', b.dataset.v === v));
  if (v === 'home') { loadCfg(); renderHome(); N && N.scan(); }
  if (v === 'fold') renderFolders();
  if (v === 'clean') cleanPrep();
  if (v === 'set') { loadCfg(); renderSettings(); }
}
$('#nav').addEventListener('click', e => { const b = e.target.closest('[data-v]'); if (b) show(b.dataset.v); });

/* ---------- Bestätigen ---------- */
function ask(title, text, okLabel, cb) {
  openSheet(title, `<p>${esc(text)}</p><button class="btn solid wide" id="askOk">${esc(okLabel)}</button><button class="btn wide" id="askNo">Abbrechen</button>`);
  $('#askOk').onclick = () => { $('#sheet').hidden = true; cb(); };
  $('#askNo').onclick = () => { $('#sheet').hidden = true; };
}

/* ---------- Einstellungen ---------- */
function sw(id, on) { return `<label class="sw"><input type="checkbox" data-set="${id}" ${on ? 'checked' : ''}><span></span></label>`; }
function row(l, s, right) { return `<div class="set"><div class="l">${l}${s ? '<small>' + s + '</small>' : ''}</div>${right}</div>`; }
function fld(id, label, val, ph, type, hint) { return `<div class="fld"><label for="f_${id}">${label}</label><input id="f_${id}" data-f="${id}" type="${type || 'text'}" value="${esc(val)}" placeholder="${esc(ph || '')}" autocomplete="off" autocapitalize="off" spellcheck="false">${hint ? '<small>' + hint + '</small>' : ''}</div>`; }
function permRow(name, why, ok, act) { return `<div class="perm"><div><b>${name}</b><small>${why}</small></div>${ok ? '<span class="st ok">✓ erlaubt</span>' : '<button class="btn st" data-act="' + act + '">Erlauben</button>'}</div>`; }
function renderSettings() {
  const p = N ? J(N.perms(), {}) : {};
  let h = '';
  h += '<div class="sec-t">Server</div>';
  h += fld('host', 'Adresse', cfg.host, '192.168.1.20 oder openmediavault.local', 'text', 'Die IP-Adresse oder der Name deines Servers im Heimnetz.');
  h += fld('share', 'Freigabe (SMB)', cfg.share, 'Fotos', 'text', 'Name der Samba-Freigabe. In OpenMediaVault: Dienste → SMB/CIFS → Freigaben.');
  h += fld('base', 'Ordner in der Freigabe', cfg.base, 'Fotos/Mein Handy', 'text', 'Hier landen die Dateien – mit den gleichen Ordnern wie auf dem Handy.');
  h += fld('user', 'Benutzername', cfg.user, 'chris', 'text');
  h += fld('pass', 'Passwort', cfg.pass, '', 'password', 'Bleibt nur auf diesem Handy gespeichert.');
  h += row('Verbindung testen', 'Prüft Anmeldung, Freigabe und Zielordner', '<button class="btn" data-act="test">Testen</button>');
  h += '<div id="testMsg" class="testmsg"></div>';
  h += '<div class="sec-t">Automatik</div>';
  h += row('Automatisch sichern', 'Wenn neue Fotos oder Videos entstehen, und zusätzlich alle paar Stunden', sw('auto', cfg.auto));
  h += row('Nur beim Laden', 'Schont den Akku. „Jetzt sichern“ geht immer', sw('charge', cfg.charge));
  h += row('Ordner wie auf dem Handy', cfg.tree !== false ? 'Auf dem Server entstehen dieselben Ordner wie auf dem Handy (z. B. DCIM/Camera). Gilt für neu gesicherte Dateien' : 'Dateien landen nach Jahr und Monat sortiert (z. B. 2026/12)', sw('tree', cfg.tree !== false));
  h += row('Statussymbol beim Sichern', 'Zeigt oben in der Statusleiste ein Symbol mit Fortschritt, solange gesichert wird – auch bei der Automatik', sw('icon', cfg.icon !== false));
  h += row('Vorhandene Fotos auch sichern', cfg.initial ? 'Alles, was schon auf dem Handy ist, wird mitgenommen' : 'Es werden nur Fotos gesichert, die ab jetzt entstehen', sw('initial', cfg.initial));
  h += row('Nur im WLAN', 'Immer an: Mobilfunk wird nie benutzt. Gesichert wird nur, wenn dein Server erreichbar ist', '<span class="muted" style="font-size:13px">✓</span>');
  h += '<div class="sec-t">Berechtigungen</div>';
  h += permRow('Fotos und Videos', 'Zum Lesen und Sichern', p.media, 'perm');
  if (p.lan !== undefined) h += permRow('Geräte im lokalen Netzwerk', 'Ohne diese Erlaubnis sperrt Android (ab Version 17) den Zugriff auf deinen Server zu Hause', p.lan, 'perm');
  h += permRow('Benachrichtigungen', 'Fortschritt während der Sicherung', p.notif, 'perm');
  h += permRow('Auch bei ausgeschaltetem Bildschirm', 'Nimmt SicherWerk aus der Akku-Optimierung, damit die Sicherung im Hintergrund nicht gebremst wird', p.battery, 'battery');
  if (U) {
    h += permRow('Über anderen Apps einblenden', 'Optional: öffnet SicherWerk nach einem Update von selbst', U.canOverlay(), 'overlay');
    h += permRow('Apps installieren', 'Für Updates aus dem Repo', U.canInstall(), 'install');
  }
  h += '<div class="sec-t">Sicherungsverlauf</div>';
  h += row('Protokoll ansehen', 'Was zuletzt gesichert wurde oder schiefging', '<button class="btn" data-act="log">Ansehen</button>');
  h += row('Alles neu prüfen', 'Vergisst, was schon gesichert war (z. B. nach neuem Server). Vorhandenes wird nicht doppelt hochgeladen', '<button class="btn" data-act="reset">Zurücksetzen</button>');
  h += '<div class="sec-t">Updates</div>';
  if (!U) h += row('Über Google Play', 'Neue Versionen kommen von selbst über den Play Store', '<span class="muted" style="font-size:13px">✓</span>');
  else {
  h += row('Umzug in den Play Store', 'Adresse schicken und über Google Play installieren', '<button class="btn" data-move="open">Ansehen</button>');
  h += row('Bei jedem Öffnen nach Updates suchen', 'Sieht bei GitHub nach (' + UPD_REPO + ')', sw('autoUpdate', app.autoUpdate));
  h += row('Jetzt nach Updates suchen', LS.get('updLast', ''), '<button class="btn" data-act="updCheck">Suchen</button>');
  }
  h += '<div class="sec-t">Info &amp; Hilfe</div>';
  h += row('Neuigkeiten', 'Was neu ist', '<button class="btn" data-act="news">Ansehen</button>');
  h += row('Einführung', 'Was SicherWerk alles kann', '<button class="btn" data-act="intro">Ansehen</button>');
  h += row('Feedback', 'Lob, Fehler oder Wünsche teilen', '<button class="btn" data-act="fb">Senden</button>');
  h += row('Datenschutz', 'Kein Konto, kein Tracking – nur dein Server', '<button class="btn" data-act="priv">Lesen</button>');
  h += `<div class="foot">SicherWerk ${VER}<br>${N ? esc(N.deviceInfo()) : ''}</div>`;
  $('#settings').innerHTML = h;
}
$('#settings').addEventListener('change', e => {
  const f = e.target.dataset.f;
  if (f) { cfg[f] = e.target.value; saveCfg(); return; }
  const k = e.target.dataset.set; if (!k) return;
  const v = e.target.checked;
  if (k === 'autoUpdate') { app.autoUpdate = v; saveApp(); }
  else { cfg[k] = v; saveCfg(); scanRes = null; }
  renderSettings();
});
$('#settings').addEventListener('click', e => {
  const b = e.target.closest('[data-act]'); if (!b) return;
  switch (b.dataset.act) {
    case 'test': {
      if (!N) return;
      const m = $('#testMsg'); m.className = 'testmsg'; m.textContent = 'Verbinde …';
      return N.test(JSON.stringify(cfg));
    }
    case 'perm': return N && N.askAll();
    case 'battery': return N && N.allowBattery();
    case 'overlay': return U && U.allowOverlay();
    case 'install': return U && U.allowInstall();
    case 'log': return openLog();
    case 'reset': return ask('Alles neu prüfen?', 'SicherWerk vergisst, was schon gesichert war, und gleicht beim nächsten Lauf alles mit dem Server ab. Dateien, die dort schon liegen, werden übersprungen.', 'Zurücksetzen', () => { N && N.resetDone(); scanRes = null; toast('Zurückgesetzt'); });
    case 'updCheck': return checkUpdate(true);
    case 'news': return openNews(NEWS.filter(newsHere).slice(0, 6), 'Neuigkeiten');
    case 'intro': return openNews(INTRO, 'Einführung');
    case 'fb': return openFeedback();
    case 'priv': return openSheet('Datenschutz', PRIVACY);
  }
});
window.onTest = (ok, msg) => { const m = $('#testMsg'); if (!m) return toast(msg); m.className = 'testmsg ' + (ok ? 'ok' : 'bad'); m.textContent = msg; };
window.onPerm = () => { if (!$('#sheet').hidden && $('#sheetTitle').textContent === 'Berechtigungen') $('#sheet').hidden = true; if (view === 'set') renderSettings(); if (view === 'fold') renderFolders(); N && N.scan(); };
function openSheet(t, html) { $('#sheetTitle').textContent = t; $('#sheetBody').innerHTML = html; $('#sheet').hidden = false; }
$('#sheetClose').addEventListener('click', () => $('#sheet').hidden = true);
$('#sheet').addEventListener('click', e => { if (e.target.id === 'sheet') $('#sheet').hidden = true; });
function openLog() {
  const l = N ? J(N.log(), []) : [];
  const body = l.length ? l.map(e => { const d = new Date(+e[0]); return `<div class="lgrow"><div class="t">${d.toLocaleDateString('de-DE', {day: '2-digit', month: '2-digit'})} ${d.toLocaleTimeString('de-DE', {hour: '2-digit', minute: '2-digit'})}</div><div>${esc(e[1])}</div></div>`; }).join('') + '<button class="btn wide" id="logClear">Protokoll leeren</button>' : '<div class="empty">Noch nichts protokolliert.</div>';
  openSheet('Protokoll', body);
  const c = $('#logClear'); if (c) c.onclick = () => { N.clearLog(); $('#sheet').hidden = true; toast('Protokoll geleert'); };
}
const PRIVACY = '<div class="ds"><h4>Kurz gesagt</h4><ul><li>Kein Konto, keine Werbung, kein Tracking.</li><li>Deine Fotos gehen nur an den Server, den du selbst einträgst – direkt, ohne Umweg über eine Cloud.</li><li>Server-Zugangsdaten liegen im privaten Speicher dieser App auf deinem Handy (für andere Apps nicht lesbar).</li></ul><h4>Was ins Internet geht</h4><ul>' + (U ? '<li>Update-Prüfung: eine Abfrage bei GitHub (' + UPD_REPO + ').</li><li>Umzug zu Google Play: Deine E-Mail-Adresse geht nur an Chris, wenn du sie selbst abschickst. Chris trägt sie bei Google Play als Tester ein.</li>' : '<li>Nichts von selbst. Installation und Updates laufen über Google Play.</li>') + '<li>Feedback nur, wenn du es selbst über das Teilen-Menü verschickst. Server-Adresse und Passwort sind nie dabei.</li></ul><h4>Hinweis</h4><ul><li>SMB wird im Heimnetz unverschlüsselt übertragen. Nutze es nur im eigenen WLAN – dafür sichert SicherWerk auch nur dort.</li></ul></div>';

/* ---------- Einführung & Neuigkeiten (Vollbild beim Öffnen) ---------- */
const ART = {
  tray: '<svg viewBox="0 0 120 120"><path d="M24 62v30a6 6 0 0 0 6 6h60a6 6 0 0 0 6-6V62 M60 36v44 M44 66l16 16 16-16" stroke-width="1.8"/><circle class="fa pulse" cx="60" cy="22" r="4.6"/></svg>',
  server: '<svg viewBox="0 0 200 200"><rect x="44" y="40" width="112" height="44" rx="10"/><rect x="44" y="96" width="112" height="44" rx="10"/><circle class="fa pulse" cx="66" cy="62" r="4"/><circle class="fm" cx="66" cy="118" r="4"/><path class="m" d="M92 62h44M92 118h44"/><g class="float"><path class="a" d="M100 152v22M90 164l10 10 10-10" stroke-width="1.8"/></g></svg>',
  wifi: '<svg viewBox="0 0 200 200"><path class="m" d="M44 90q56-48 112 0"/><path d="M62 112q38-32 76 0"/><path class="a" d="M80 134q20-16 40 0"/><circle class="fa pulse" cx="100" cy="154" r="6"/></svg>',
  bolt: '<svg viewBox="0 0 200 200"><rect x="62" y="28" width="76" height="144" rx="14"/><path class="m" d="M86 40h28"/><path class="a" d="M106 70l-18 32h22l-14 30" stroke-width="2"/><circle class="fa pulse" cx="100" cy="156" r="3.5"/></svg>',
  go: '<svg viewBox="0 0 200 200"><rect x="40" y="70" width="120" height="60" rx="30" class="a"/><path class="m" d="M78 100h44"/><g class="float"><path d="M100 36v22M90 48l10 10 10-10"/></g></svg>',
  folder: '<svg viewBox="0 0 200 200"><path d="M36 74a10 10 0 0 1 10-10h34l14 16h60a10 10 0 0 1 10 10v54a10 10 0 0 1-10 10H46a10 10 0 0 1-10-10z"/><path class="m" d="M60 120h50M60 138h30"/><circle class="fa pulse" cx="140" cy="120" r="5"/></svg>',
  clean: '<svg viewBox="0 0 200 200"><rect x="62" y="28" width="76" height="144" rx="14"/><path class="m" d="M86 40h28"/><path class="a" d="M80 98l14 14 28-30" stroke-width="2.2"/><g class="float"><path class="m" d="M150 130l12 12 12-12M162 100v42"/></g></svg>',
  feedback: '<svg viewBox="0 0 200 200"><path d="M46 52h108a14 14 0 0 1 14 14v52a14 14 0 0 1-14 14H96l-30 24v-24H46a14 14 0 0 1-14-14V66a14 14 0 0 1 14-14z"/><path class="m" d="M60 80h80M60 98h52"/><circle class="fa pulse" cx="150" cy="58" r="6"/></svg>',
  update: '<svg viewBox="0 0 200 200"><path d="M150 100a50 50 0 1 1-14.6-35.4"/><path d="M150 46v22h-22"/><g class="float"><path class="a" d="M100 78v40M86 104l14 14 14-14" stroke-width="1.8"/></g></svg>',
  nav: '<svg viewBox="0 0 200 200"><rect x="28" y="40" width="144" height="120" rx="16"/><path class="m" d="M28 132h144"/><path class="m" d="M40 146h18M70 146h18M100 146h22M134 146h14"/><circle class="fa pulse" cx="144" cy="154" r="2.5"/><path class="m" d="M48 64h70M48 82h50"/></svg>',
  boxi: '<svg viewBox="0 0 120 120"><g class="float"><rect x="26" y="42" width="68" height="56" rx="14" stroke-width="2.2"/><circle class="fa pulse" cx="60" cy="24" r="5"/><path d="M41 70q6-8 12 0M67 70q6-8 12 0" stroke-width="1.8"/><path d="M49 80q11 10 22 0" stroke-width="1.8"/></g></svg>'
};
const INTRO = [
  {art: 'tray', t: 'Willkommen bei SicherWerk', p: 'Deine Fotos und Videos landen automatisch auf deinem eigenen Server zu Hause – ohne Cloud-Dienst, ohne Konto, ohne Abo.'},
  {art: 'server', t: 'Dein Server, deine Daten', p: 'SicherWerk spricht SMB, das Dateifreigabe-Protokoll jedes NAS und von OpenMediaVault, Samba oder Windows. Du trägst Adresse, Freigabe und Zugang einmal ein – fertig.'},
  {art: 'wifi', t: 'Nur im Heim-WLAN', p: 'Gesichert wird nur, wenn dein Server erreichbar ist. Mobilfunk bleibt unberührt, unterwegs passiert nichts.'},
  {art: 'bolt', t: 'Automatisch beim Laden', p: 'Neue Fotos wandern von selbst auf den Server, sobald das Handy am Ladekabel hängt. So bleibt der Akku unbelastet. Die Bedingung kannst du abschalten.'},
  {art: 'go', t: 'Jetzt sichern', p: 'Du willst nicht warten? Ein Tipp startet die Sicherung sofort, mit Fortschritt und Benachrichtigung. Jede Datei landet im gleichen Ordner wie auf dem Handy.'},
  {art: 'folder', t: 'Ordner wählen', p: 'Kamera, WhatsApp, Screenshots: Du bestimmst, aus welchen Ordnern gesichert wird. Neue Ordner werden automatisch mitgenommen.'},
  {art: 'clean', t: 'Später Platz freigeben', p: 'SicherWerk löscht nie von selbst. Unter „Aufräumen“ prüft es erst auf dem Server, dass jede Datei vollständig liegt – und Android fragt dich dann noch einmal.'},
  {art: 'boxi', t: 'Das ist Boxi', p: 'Boxi zeigt dir, wie es um deine Sicherung steht: fröhlich, wenn alles gesichert ist, verschlafen, solange noch nichts eingerichtet ist. Tipp ihn an für einen Hinweis.'},
  {art: 'feedback', t: 'Feedback & Updates', p: 'Unten in der Leiste: Feedback mit Vorauswahl und Einstellungen. ' + (U ? 'Neue Versionen findet SicherWerk bei jedem Öffnen selbst.' : 'Neue Versionen kommen über Google Play.')}
];
const NEWS = [
  {v: '1.18', nur: 'play', art: 'update', t: 'Jetzt über Google Play', p: 'SicherWerk kommt ab jetzt über Google Play und wird dort aktualisiert. Deine Einstellungen und der Sicherungsverlauf bleiben erhalten.'},
  {v: '1.18', nur: 'direkt', art: 'update', t: 'SicherWerk zieht um', p: 'Neue Versionen gibt es ab jetzt über Google Play. Das ist die letzte Version auf dem bisherigen Weg. Der Hinweis danach zeigt dir, wie es weitergeht.'},
  {v: '1.17', art: 'folder', t: 'Ordner aufklappen beim Sichern', p: 'Auch bei „Ordner“ lassen sich DCIM, Pictures & Co. jetzt mit dem Pfeil öffnen. Du wählst einzelne Unterordner zum Sichern aus, oder schaltest einen oberen Ordner mit allem darunter an oder aus.'},
  {v: '1.16', art: 'bolt', t: 'Schneller übertragen', p: 'SicherWerk schickt jetzt mehrere Datenblöcke gleichzeitig an den Server, statt nach jedem auf die Antwort zu warten. Jede Antwort wird einzeln geprüft, und nach jeder Datei muss der Server genau die gesendete Größe melden – sonst gilt sie nicht als gesichert.'},
  {v: '1.15', art: 'folder', t: 'Ordner wie auf dem Handy', p: 'Auf dem Server legt SicherWerk jetzt dieselben Ordner an wie auf deinem Handy: DCIM/Camera, Pictures/Screenshots, Movies … Wer lieber nach Jahr und Monat sortiert, schaltet das in den Einstellungen um. Schon gesicherte Dateien bleiben, wo sie sind.'},
  {v: '1.14', art: 'clean', t: 'Alles aufsteigend', p: 'Die Ordner im Aufräumen sind jetzt alphabetisch von A bis Z sortiert – auch die Unterordner.'},
  {v: '1.13', art: 'clean', t: 'Ordner zum Aufklappen', p: 'Im Aufräumen zeigen sich die Ordner jetzt als Baum: DCIM, Pictures oder Movies lassen sich mit dem Pfeil öffnen, darunter wählst du jeden Unterordner einzeln aus. Der Schalter und „Nie aufräumen“ am oberen Ordner gelten für alles darunter.'},
  {v: '1.12', art: 'clean', t: 'Aufräumen mit Farbe', p: '„Alle / keine“ leuchtet rot, „Nie aufräumen“ und geschützte Ordner grün, der Knopf „Platz freigeben“ trägt einen roten Schein. So erkennst du auf einen Blick, was Platz freigibt und was geschützt bleibt.'},
  {v: '1.10', art: 'bolt', t: 'Fortschritt in der Benachrichtigung', p: 'Die Benachrichtigung zählt jetzt zuverlässig mit – auch wenn die App geschlossen oder der Bildschirm aus ist: „Sichere 1187 von 5993 · 41 % · 8,4 MB/s“.'},
  {v: '1.9', art: 'bolt', t: 'Übertragungsgeschwindigkeit', p: 'Während der Sicherung siehst du jetzt die Geschwindigkeit (z. B. 8,4 MB/s) und die geschätzte Restzeit – auf der Startseite, in den Details und im Statussymbol. Das Protokoll hält fest, wann und warum eine Sicherung gestartet und beendet wurde.'},
  {v: '1.8', art: 'clean', t: 'Ordner schützen', p: 'Im Aufräumen siehst du jetzt alle Ordner deines Handys. Mit „Nie aufräumen“ schützt du einzelne Ordner dauerhaft – aus ihnen wird nie etwas gelöscht, egal was du sonst auswählst.'},
  {v: '1.7', art: 'wifi', t: 'Zugriff aufs Heimnetz', p: 'Android 17 sperrt Apps standardmäßig vom Heimnetz aus. SicherWerk fragt jetzt nach der Erlaubnis „Geräte im lokalen Netzwerk“. Danach erreicht auch ein Handy mit Android 17 deinen Server.'},
  {v: '1.6', art: 'clean', t: 'Aufräumen nach Maß', p: 'Im Aufräumen wählst du jetzt den Zeitraum frei (von – bis Aufnahmedatum) und bestimmst, aus welchen Ordnern Platz freigegeben wird. Jeder Ordner zeigt, wie viele Dateien und wie viel Platz im Zeitraum drinstecken.'},
  {v: '1.5', art: 'wifi', t: 'Lämpchen mit echter Abfrage', p: 'Server, WLAN, Automatik und Laden werden jetzt wirklich abgefragt. Was verfügbar ist, leuchtet dezent grün und flackert leicht; was fehlt, bleibt dunkel.'},
  {v: '1.4', art: 'wifi', t: 'Zäher bei WLAN-Aussetzern', p: 'Wenn das WLAN bei ausgeschaltetem Bildschirm kurz weg ist, wartet SicherWerk bis zu drei Minuten und macht dann weiter, statt abzubrechen. Wird ein Lauf vom System beendet, steht der Grund im Protokoll.'},
  {v: '1.3', art: 'bolt', t: 'Statussymbol beim Sichern', p: 'Sobald SicherWerk im Hintergrund Dateien überträgt, erscheint oben in der Statusleiste ein Symbol mit Fortschritt („Sichere 12 von 41 · 37 %“) und einem Knopf zum Anhalten. Zu Hause schaut die Automatik jetzt jede Stunde nach, ob etwas offen ist.'},
  {v: '1.2', art: 'go', t: 'Details je Datei', p: 'Neben der Gesamtanzeige siehst du jetzt bei jeder Datei, wie weit sie ist: in Prozent, mit Größe. Dazu die zuletzt erledigten, die nächsten und eventuelle Fehler. Antippen: „Details ansehen“ unter dem Fortschritt.'},
  {v: '1.1', art: 'bolt', t: 'Sichern bei ausgeschaltetem Bildschirm', p: 'Während einer Sicherung hält SicherWerk Prozessor und WLAN wach, damit sie auch im Standby durchläuft. Unter Einstellungen → Berechtigungen kannst du zusätzlich die Akku-Optimierung für die App abschalten.'},
  {v: '1.0', art: 'tray', t: 'SicherWerk ist da', p: 'Fotos und Videos per SMB auf deinen eigenen Server sichern: automatisch, nur im Heim-WLAN und nur beim Laden – oder per Knopf. Platz freigeben erst nach Prüfung auf dem Server.'}
];
const newsHere = n => !n.nur || n.nur === (U ? 'direkt' : 'play');
const vNum = v => String(v || '0').split('.').reduce((a, x, i) => a + (+x || 0) / Math.pow(100, i), 0);
let newsIdx = 0, newsList = [];
function maybeShowNews() {
  const seen = LS.get('newsSeen', null);
  LS.set('newsSeen', VER);
  if (!seen) {
    const neu = NEWS.filter(n => newsHere(n) && n.v === VER);
    return openNews(INTRO.concat(neu.length ? [{art: 'tray', t: 'Neu in ' + VER, p: neu.map(n => n.t).join(' · ')}] : []), 'Willkommen · Version ' + VER, true);
  }
  if (seen === VER) return askPermsOnce();
  const list = NEWS.filter(n => newsHere(n) && vNum(n.v) > vNum(seen) && vNum(n.v) <= vNum(VER));
  if (list.length) openNews(list, 'Neu seit Version ' + seen);
  else askPermsOnce();
}
let afterNews = false;
function openNews(list, kicker, first) {
  afterNews = !!first;
  newsList = list; newsIdx = 0;
  $('#newsKicker').textContent = kicker || 'Neuigkeiten';
  $('#newsTrack').innerHTML = list.map(n => `<div class="slide"><div class="art">${ART[n.art] || ''}</div><div class="tag">${n.v ? 'Version ' + n.v : 'SicherWerk'}</div><h3>${n.t}</h3><p>${n.p}</p></div>`).join('');
  $('#newsDots').innerHTML = list.map((_, i) => `<i class="${i ? '' : 'on'}"></i>`).join('');
  $('#news').hidden = false; $('#newsTrack').scrollLeft = 0; newsMark(0);
}
function newsMark(i) {
  newsIdx = i;
  $$('#newsDots i').forEach((d, k) => d.classList.toggle('on', k === i));
  $$('#newsTrack .slide').forEach((d, k) => d.classList.toggle('vis', k === i));
  $('#newsNext').textContent = i === newsList.length - 1 ? 'Los geht’s' : 'Weiter';
}
function closeNews() { $('#news').hidden = true; if (afterNews) { afterNews = false; askPermsOnce(); } }
$('#newsTrack').addEventListener('scroll', e => { const t = e.target, i = Math.round(t.scrollLeft / t.clientWidth); if (i !== newsIdx) newsMark(i); });
$('#newsNext').addEventListener('click', () => {
  if (newsIdx >= newsList.length - 1) return closeNews();
  const t = $('#newsTrack'); t.scrollTo({left: (newsIdx + 1) * t.clientWidth, behavior: 'smooth'}); newsMark(newsIdx + 1);
});
$('#newsClose').addEventListener('click', closeNews);

/* ---------- Berechtigungen: einmal gesammelt beim ersten Start ---------- */
function askPermsOnce() {
  if (!N || LS.get('permAsked', false)) return;
  LS.set('permAsked', true);
  const p = J(N.perms(), {});
  if (p.media && p.notif && p.lan !== false) return;
  openSheet('Berechtigungen', '<p>Damit SicherWerk arbeiten kann, braucht es ein paar Erlaubnisse. Android fragt gleich danach:</p>' +
    '<div class="perm"><div><b>Fotos und Videos</b><small>Zum Lesen und Sichern auf deinen Server. Dazu gehört der Aufnahmeort, damit Originale unverändert ankommen.</small></div></div>' +
    '<div class="perm"><div><b>Geräte im lokalen Netzwerk</b><small>Damit SicherWerk deinen Server zu Hause erreicht (Android ab Version 17).</small></div></div>' +
    '<div class="perm"><div><b>Benachrichtigungen</b><small>Zeigt den Fortschritt, solange gesichert wird.</small></div></div>' +
    '<p class="muted" style="font-size:12.5px">' + (U ? 'Alles Weitere (Neustart nach Updates, Apps installieren)' : 'Die Akku-Optimierung') + ' findest du später in den Einstellungen.</p>' +
    '<button class="btn solid wide" id="permGo">Weiter</button>');
  $('#permGo').onclick = () => { N.askAll(); };
}

/* ---------- Feedback ---------- */
const FB = {
  type: ['Lob', 'Fehler', 'Idee / Wunsch', 'Frage'],
  area: ['Sicherung', 'Automatik', 'Ordner', 'Aufräumen', 'Server-Verbindung', 'Boxi', 'Updates', 'Design', 'Sonstiges'],
  quick: ['Sicherung startet nicht', 'Server nicht erreichbar', 'Anmeldung klappt nicht', 'Neue Fotos werden nicht gesichert', 'Akku wird stärker belastet', 'Dateien doppelt auf dem Server', 'Aufräumen löscht nicht', 'Update klappt nicht', 'Gefällt mir sehr']
};
const fbSel = {type: 'Lob', area: new Set(), quick: new Set(), rate: 0};
function fbRender() {
  $('#fbType').innerHTML = FB.type.map(t => `<button class="chip ${fbSel.type === t ? 'on' : ''}" data-fbt="${t}">${t}</button>`).join('');
  $('#fbArea').innerHTML = FB.area.map(t => `<button class="chip ${fbSel.area.has(t) ? 'on' : ''}" data-fba="${t}">${t}</button>`).join('');
  $('#fbQuick').innerHTML = FB.quick.map(t => `<button class="chip ${fbSel.quick.has(t) ? 'on' : ''}" data-fbq="${t}">${t}</button>`).join('');
  const words = ['', 'geht so', 'okay', 'gut', 'sehr gut', 'großartig'];
  $('#fbRate').innerHTML = [1, 2, 3, 4, 5].map(i => `<button class="${i <= fbSel.rate ? 'on' : ''}" data-fbr="${i}" aria-label="${i} von 5"></button>`).join('') + `<span>${fbSel.rate ? fbSel.rate + ' / 5 · ' + words[fbSel.rate] : 'antippen'}</span>`;
}
const devInfo = () => { try { return N ? N.deviceInfo() : navigator.userAgent; } catch (e) { return ''; } };
function openFeedback() { fbRender(); $('#fbDevInfo').textContent = 'SicherWerk ' + VER + ' · ' + devInfo(); $('#fb').hidden = false; }
function closeFeedback() { $('#fb').hidden = true; }
function fbCompose() {
  const L = ['SicherWerk ' + VER + ' – Feedback', '', 'Art: ' + fbSel.type];
  if (fbSel.area.size) L.push('Bereich: ' + [...fbSel.area].join(', '));
  if (fbSel.rate) L.push('Bewertung: ' + '●'.repeat(fbSel.rate) + '○'.repeat(5 - fbSel.rate) + ' (' + fbSel.rate + '/5)');
  if (fbSel.quick.size) L.push('', ...[...fbSel.quick].map(q => '• ' + q));
  const txt = $('#fbText').value.trim(); if (txt) L.push('', txt);
  if ($('#fbDev').checked) {
    loadStatus();
    L.push('', '—', 'App: SicherWerk ' + VER, 'Gerät: ' + devInfo(),
      'Server: ' + (cfg.configured ? 'eingetragen' : 'nicht eingetragen') + ' · Automatik ' + (cfg.auto ? 'an' : 'aus') + ' · nur beim Laden ' + (cfg.charge ? 'ja' : 'nein'),
      'Gesichert: ' + (st.doneTotal || 0) + ' · Letzte Meldung: ' + (st.lastMsg || '–'));
  }
  return L.join('\n');
}
$('#fb').addEventListener('click', e => {
  if (e.target.id === 'fb') return closeFeedback();
  const b = e.target.closest('[data-fbt],[data-fba],[data-fbq],[data-fbr]'); if (!b) return;
  if (b.dataset.fbt) fbSel.type = b.dataset.fbt;
  const tog = (set, v) => set.has(v) ? set.delete(v) : set.add(v);
  if (b.dataset.fba) tog(fbSel.area, b.dataset.fba);
  if (b.dataset.fbq) tog(fbSel.quick, b.dataset.fbq);
  if (b.dataset.fbr) fbSel.rate = +b.dataset.fbr === fbSel.rate ? 0 : +b.dataset.fbr;
  fbRender();
});
$('#fbClose').addEventListener('click', closeFeedback);
$('#fbSend').addEventListener('click', () => {
  const text = fbCompose();
  if (N) N.share('SicherWerk ' + VER + ' – Feedback', text);
  else { try { navigator.clipboard.writeText(text); toast('In die Zwischenablage kopiert'); } catch (e) {} }
  closeFeedback(); $('#fbText').value = ''; fbSel.area.clear(); fbSel.quick.clear(); fbSel.rate = 0;
});

/* ---------- Selbst-Update über den Repo-Kanal (latest.json) ---------- */
let updInfo = null, sessionSkip = '';
async function checkUpdate(manual) {
  if (!manual && (!app.autoUpdate)) return;
  if (!U) return;
  if (!$('#upd').hidden) return;
  try {
    const r = await (await fetch('https://raw.githubusercontent.com/' + UPD_REPO + '/main/latest.json?t=' + Date.now(), {cache: 'no-store'})).json();
    const tag = String(r.version || '');
    LS.set('updLast', 'Zuletzt geprüft: ' + new Date().toLocaleString('de-DE', {day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit'}) + ' · neueste Version ' + (tag || '–'));
    if (view === 'set') renderSettings();
    if (!tag || !r.url || vNum(tag) <= vNum(VER)) { if (manual) toast('SicherWerk ist aktuell'); return; }
    if (!manual && sessionSkip === tag) return;
    updInfo = {tag, url: r.url, size: r.size, sha: r.sha256, notes: r.notes || '', date: r.date};
    openUpd();
  } catch (e) { if (manual) toast('Update-Suche fehlgeschlagen'); }
}
function openUpd() {
  const u = updInfo; if (!u) return;
  $('#updTitle').textContent = 'Update auf ' + u.tag + ' verfügbar';
  $('#updSub').textContent = 'Installiert: ' + VER + (u.size ? ' · ' + (u.size / 1048576).toFixed(2).replace('.', ',') + ' MB' : '') + (u.date ? ' · ' + new Date(u.date).toLocaleDateString('de-DE') : '');
  $('#updNotes').textContent = u.notes.replace(/[#*`]/g, '').trim() || 'Neue Version von SicherWerk.';
  $('#updBar').hidden = true; $('#updState').textContent = ''; $('#updGo').disabled = false; $('#updGo').textContent = 'Jetzt installieren';
  $('#updRelaunch').hidden = !U || U.canOverlay();
  $('#upd').hidden = false;
}
function closeUpd() { $('#upd').hidden = true; if (updInfo) sessionSkip = updInfo.tag; }
$('#updClose').addEventListener('click', closeUpd);
$('#relaunchAllow').addEventListener('click', () => U && U.allowOverlay());
$('#updGo').addEventListener('click', () => {
  if (!updInfo) return;
  if (!U) return;
  if (!U.canInstall()) {
    LS.set('pendingUpd', Object.assign({at: Date.now()}, updInfo));
    $('#updState').textContent = 'Erlaube SicherWerk einmalig „Unbekannte Apps installieren“. Danach geht es automatisch weiter.';
    return U.allowInstall();
  }
  $('#updGo').disabled = true; $('#updGo').textContent = 'Lade herunter …';
  $('#updBar').hidden = false; $('#updFill').style.width = '0';
  U.installUpdate(updInfo.url, updInfo.size || 0, updInfo.sha || '');
});
window.onUpdProgress = pc => {
  if (pc > 100) { $('#updFill').style.width = '100%'; $('#updGo').textContent = 'Installation läuft …'; $('#updState').textContent = 'Android fragt gleich nach der Bestätigung. Danach startet SicherWerk neu.'; return; }
  $('#updFill').style.width = pc + '%'; $('#updState').textContent = pc + ' %';
};
window.onUpdError = m => { $('#updGo').disabled = false; $('#updGo').textContent = 'Erneut versuchen'; $('#updState').textContent = 'Fehler: ' + m; };
function resumePendingUpdate() {
  const p = LS.get('pendingUpd', null); if (!p) return false;
  LS.set('pendingUpd', null);
  if (Date.now() - p.at > 10 * 60000 || !U || !U.canInstall() || vNum(p.tag) <= vNum(VER)) return false;
  updInfo = p; openUpd(); setTimeout(() => $('#updGo').click(), 400); return true;
}

/* ---------- Zurück-Taste / Fortsetzen ---------- */
window.onBack = () => {
  for (const id of ['#upd', '#fb', '#sheet', '#news']) if (!$(id).hidden) { if (id === '#upd') closeUpd(); else if (id === '#news') closeNews(); else $(id).hidden = true; return true; }
  if (view !== 'home') { show('home'); return true; }
  return false;
};
window.onResume = () => {
  sessionSkip = ''; srvAt = 0;
  loadCfg(); loadStatus(); wasRunning = !!st.running;
  if (view === 'home') { renderHome(); N && N.scan(); }
  if (view === 'set') renderSettings();
  if (view === 'fold') renderFolders();
  setTimeout(() => { if (!resumePendingUpdate()) checkUpdate(false); }, 800);
};

/* ---------- Start ---------- */
loadCfg(); loadStatus(); wasRunning = !!st.running;
renderHome(); N && N.scan();
(() => {
  const sp = $('#splash'); if (!sp) return;
  const hide = () => { sp.classList.add('out'); setTimeout(() => { sp.remove(); maybeShowNews(); }, 300); };
  setTimeout(hide, 1150);
  sp.addEventListener('click', hide, {once: true});
})();
setTimeout(() => { if (!resumePendingUpdate()) checkUpdate(false); }, 2600);
setTimeout(() => { try { const v = N ? N.updatedTo() : ''; if (v) toast('SicherWerk ' + v + ' ist installiert'); } catch (e) {} }, 2300);
