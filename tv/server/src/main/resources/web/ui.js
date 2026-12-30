'use strict';
// Pieces shared by all screens: texts, requests, focus with the remote, the stack of open screens, cards.
const engine = (navigator.userAgent.match(/Chrom\w*\/(\d+)/) || [])[1] || '?';
const COLOURS = [['أحمر', 'Red', '#FF0033'], ['فيروزي', 'Teal', '#14A3A1'], ['أزرق', 'Blue', '#6EA8FF'], ['بنفسجي', 'Purple', '#B79CFF'], ['برتقالي', 'Orange', '#FFA65C'], ['وردي', 'Pink', '#FF8FB8'], ['كهرماني', 'Amber', '#F2A72B']];
let lib = { shows: [], going: [], subs: [], playlists: [], history: [], progress: [], searches: [], settings: {} }, seen = new Map();

// Fixed while the page is open: a change made on another device must not mix two languages on one screen.
let english = null;
const T = (ar, en) => english ? en : ar;

function h(tag, cls, ...kids) {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  for (const k of kids) if (k != null) e.append(k);
  return e;
}
/** Something the remote can stand on. */
function key(cls, act, ...kids) {
  const b = h('button', 'f ' + cls, ...kids);
  b.type = 'button'; b.onclick = act;
  return b;
}
const ICONS = {
  erase: 'M8 5h12v14H8l-6-7zM11.5 9.5l5 5M16.5 9.5l-5 5',
  mic: 'M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V21M8.5 21h7',
  search: 'M10 4a6 6 0 1 0 0 12 6 6 0 0 0 0-12zm4.5 10.5L20 20', prev: 'M6 5v14M19 5L9 12l10 7z', next: 'M18 5v14M5 5l10 7-10 7z',
  play: 'M7 4l13 8-13 8z', movies: 'M3 5h18v14H3zM7.5 5v14M16.5 5v14M3 9.7h4.5M3 14.3h4.5M16.5 9.7H21M16.5 14.3H21', mine: 'M3 6h6l2 2.5h10V20H3zM10.5 11.5v5l4-2.5z',
  home: 'M4 10.5L12 4l8 6.5V20h-5.5v-6h-5v6H4z', live: 'M12 10a2 2 0 1 0 0 4 2 2 0 0 0 0-4zM7 7a7 7 0 0 0 0 10M17 7a7 7 0 0 1 0 10M4 4a11 11 0 0 0 0 16M20 4a11 11 0 0 1 0 16', subs: 'M3.5 9.5h17V20h-17zM5.5 6h13M8 2.8h8', lists: 'M4 6h16M4 12h10M4 18h10M17 12l5 3.5-5 3.5z',
  // Google's Material icon, Apache licence 2.0.
  settings: 'M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z',
  cc: 'M3 5h18v14H3zM10.8 10.4a2 2 0 1 0 0 3.2M17.3 10.4a2 2 0 1 0 0 3.2', add: 'M4 7h16M4 12h9M4 17h7M17.5 12.5v8M13.5 16.5h8', check: 'M5 12.5l4.5 4.5L19 7.5', phone: 'M7 2.5h10v19H7zM11 18.5h2', again: 'M4 12a8 8 0 1 0 3-6.2M4 4v4h4', close: 'M6 6l12 12M18 6L6 18', pause: 'M8 5v14M16 5v14',
};
function icon(name) {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg'), p = document.createElementNS(s.namespaceURI, 'path');
  s.setAttribute('viewBox', '0 0 24 24'); p.setAttribute('d', ICONS[name]);
  const solid = ['prev', 'next', 'play', 'pause', 'settings'].includes(name);
  for (const [k, v] of [['fill', solid ? 'currentColor' : 'none'], ['stroke', name === 'settings' ? 'none' : 'currentColor'], ['stroke-width', '2'], ['stroke-linejoin', 'round'], ['stroke-linecap', 'round']]) p.setAttribute(k, v);
  s.append(p); return s;
}

async function api(path, query, body) {
  const q = query ? '?' + new URLSearchParams(query) : '';
  const r = await fetch('/api/' + path + q, body ? { method: 'POST', body: JSON.stringify(body) } : {});
  if (!r.ok) throw new Error(await r.text());
  return r.json();
}
const report = text => fetch('/api/report', { method: 'POST', body: text + ' · Chromium ' + engine + ' · ' + navigator.userAgent }).catch(() => {});

function keep(l) {
  if (english === null) english = !!l.settings.english;
  lib = l; seen = new Map(l.progress.map(([u, pos, part]) => [u, { pos, part }]));
  document.documentElement.style.setProperty('--accent', (COLOURS[l.settings.accent] || COLOURS[0])[2]);
  document.documentElement.classList.toggle('light', !!l.settings.light);
  document.documentElement.lang = english ? 'en' : 'ar';
  document.documentElement.dir = english ? 'ltr' : 'rtl';
}
const change = async (op, o) => { try { keep(await api('change', null, { op, ...o })); } catch (e) { toast(T('لم يُحفظ التغيير. تأكد أن WeTube مفتوح على الكمبيوتر.', 'Not saved. Check that WeTube is open on the computer.')); throw e; } };

let toastTimer = 0;
function toast(text) {
  const t = document.getElementById('toast');
  t.textContent = text; t.className = 'on';
  clearTimeout(toastTimer); toastTimer = setTimeout(() => t.className = '', 3500);
}

// ---- Open screens. The browser's Back button closes the top one, so each has an entry in the browser's history. ----
const stack = [];
const top_ = () => stack[stack.length - 1];

function show(view) {
  const old = top_();
  if (old) { old.focus = document.activeElement; if (!view.over) old.el.classList.add('under'); }
  // Moving a video that runs would stop it.
  if (!view.el.isConnected) document.getElementById('views').append(view.el);
  stack.push(view);
  if (stack.length === 1) history.replaceState({ depth: 1 }, ''); else history.pushState({ depth: stack.length }, '');
  enter(view);
}
/** The screen's own starting place, or the first thing on it. */
function enter(view) {
  const first = view.start && view.start() || view.el.querySelector('.f');
  if (first) go(first);
}
let afterBack = null;
function back(then) { if (stack.length > 1) { afterBack = then || null; history.back(); } }
function drop() {
  const v = stack.pop();
  if (v.close) v.close();
  v.el.remove();
  const now = top_();
  now.el.classList.remove('under');
  refresh(now, now.focus);
}
/** Draws a screen's changed parts again and puts the focus back on the same video. */
function refresh(view, at) {
  if (view.again) view.again();
  at = at && at.closest && at.closest('.f');
  const same = at && (at.isConnected ? at : at.v && [...view.el.querySelectorAll('.card')].find(c => c.v && c.v.url === at.v.url));
  if (same && !same.classList.contains('tab')) go(same); else enter(view);
}
let backAt = 0;
addEventListener('popstate', e => {
  backAt = Date.now();
  // The screen may need Back for itself first, such as the player hiding its buttons.
  const v = top_();
  if (!afterBack && v.onBack && v.onBack()) { history.pushState({ depth: stack.length }, ''); return; }
  const depth = Math.max(1, e.state && e.state.depth || 1);
  while (stack.length > depth) drop();
  const f = afterBack; afterBack = null;
  if (f) f();
});

// ---- The remote ----
/** The page jumps instead of sliding: a TV draws too slowly to slide, and the next press would wait for it. */
function go(e) {
  e.focus({ preventScroll: true });
  if (document.activeElement !== e) return;
  if (e.closest('.rail')) return;
  const row = e.closest('.r'); if (row) row.last = e;
  // A row of videos goes to the top with its title, and the video in it to the row's beginning.
  if (!e.closest('.player') || e.closest('.strip')) e.scrollIntoView({ block: e.closest('.player') ? 'nearest' : e.classList.contains('card') ? 'start' : 'center', inline: e.classList.contains('card') ? 'start' : 'nearest', behavior: 'auto' });
}
const stops = row => [...row.querySelectorAll('.f')].filter(e => e.offsetParent !== null || e.getClientRects().length);
/** Onto the rail at the side, which remembers where to go back to. */
function toRail(view, from) { view.left = from; go(view.el.querySelector('.tab.on')); }
function move(dx, dy, repeat) {
  const view = top_(), at = document.activeElement && document.activeElement.closest('.f');
  if (!at || !view.el.contains(at)) return enter(view);
  const aside = english ? -1 : 1; // the side the rail is on
  if (at.closest('.rail')) {
    const all = [...at.parentElement.children];
    if (dy) { const e = all[all.indexOf(at) + dy]; if (e) go(e); }
    else if (dx !== aside) { if (view.left && view.left.isConnected) go(view.left); else enter(view); }
    return;
  }
  const row = at.closest('.r');
  if (dx) {
    const all = stops(row), step = getComputedStyle(row).direction === 'rtl' ? -dx : dx;
    const e = all[all.indexOf(at) + step];
    // Only a press of its own opens the rail, not a key held to run back along a row.
    if (e) go(e); else if (dx === aside && !repeat && view.rail) toRail(view, at);
    return;
  }
  const rows = [...view.el.querySelectorAll('.r')].filter(r => stops(r).length), i = rows.indexOf(row) + dy;
  if (i < 0 || i >= rows.length) return;
  const all = stops(rows[i]), x = at.getBoundingClientRect(), mid = x.left + x.width / 2;
  const far = e => { const b = e.getBoundingClientRect(); return Math.abs(b.left + b.width / 2 - mid); };
  // A row that slides sideways goes on from where it was left; the others from the nearest place.
  go(rows[i].classList.contains('strip') && rows[i].last && rows[i].last.isConnected ? rows[i].last
    : all.reduce((a, b) => far(b) < far(a) ? b : a));
}

// Opened as an app on the TV, not in its browser.
const inApp = /[?&]app=1/.test(location.search);
const leaveApp = () => choose(T('إغلاق WeTube؟', 'Close WeTube?'), [{ name: T('لا', 'No'), act: () => {} }, { name: T('نعم، أغلقه', 'Yes, close it'), act: () => { if (window.PalmSystem && PalmSystem.platformBack) PalmSystem.platformBack(); else window.close(); } }]);
let pressed = null, held = false, holdTimer = 0;
function hold(e) {
  pressed = e; held = false; clearTimeout(holdTimer);
  if (e.menu) holdTimer = setTimeout(() => { held = true; e.menu(); }, 650);
}
addEventListener('keydown', e => {
  const k = e.keyCode, view = top_();
  if (!view) return;
  const typing = document.activeElement && document.activeElement.tagName === 'INPUT';
  if (k === 461 || k === 27 || (k === 8 && !typing)) {
    e.preventDefault();
    if (typing && view.quit) { view.quit(); return; }
    if (typing) { go(document.activeElement.closest('.f')); return; }
    // Some browsers also go back by themselves: only do it when that did not happen.
    const t = Date.now();
    setTimeout(() => { if (backAt >= t) return; if (stack.length > 1) history.back(); else if (inApp) leaveApp(); }, 120);
    return;
  }
  if (view.onKey && view.onKey(k, e)) { e.preventDefault(); return; }
  if (typing && (k === 37 || k === 39)) return;
  if (k === 37) move(-1, 0, e.repeat); else if (k === 39) move(1, 0, e.repeat); else if (k === 38) move(0, -1); else if (k === 40) move(0, 1);
  else if (k === 13 && typing) { document.activeElement.done(); }
  else if (k === 13) { const f = document.activeElement.closest('.f'); if (!e.repeat && f) hold(f); }
  else return;
  e.preventDefault();
});
addEventListener('keyup', e => {
  if (e.keyCode !== 13 || !pressed) return;
  clearTimeout(holdTimer);
  const p = pressed; pressed = null;
  if (!held && p.isConnected) p.click();
});
// The Magic Remote's pointer: what it points at has the focus; holding opens the same menu as holding OK.
let px = 0, py = 0, winX = 0, winY = 0;
addEventListener('mousemove', e => {
  // Lists that slide under a resting pointer also send this, and must not take the focus.
  if (e.screenX === px && e.screenY === py) return;
  px = e.screenX; py = e.screenY; winX = e.clientX; winY = e.clientY;
  over = e.target; pointed(over);
});
function pointed(at) {
  const f = at && at.closest && at.closest('.f');
  if (f && f !== document.activeElement && document.activeElement.tagName !== 'INPUT' && top_().el.contains(f)) f.focus({ preventScroll: true });
}
// In the TV's browser the arrows move the pointer and never reach the page, and a pointer cannot go past the edge of
// the screen. So resting it near an edge moves what is under it: a row sideways, the page up and down.
let over = null, movedAt = 0, sliding = 0, lookedAt = 0;
addEventListener('mousemove', () => { movedAt = Date.now(); if (!sliding) sliding = requestAnimationFrame(slide); }, true);
document.addEventListener('mouseleave', () => { movedAt = 0; });
function slide() {
  sliding = 0;
  const view = top_();
  if (!view || Date.now() - movedAt > 4000) return;
  const w = innerWidth, high = innerHeight, near = (at, size, zone) => at < zone ? at / zone - 1 : at > size - zone ? 1 - (size - at) / zone : 0;
  const inside = sel => over && over.isConnected && over.closest && over.closest(sel);
  const x = near(winX, w, w * .09), y = near(winY, high, high * .13), row = x && inside('.strip');
  let box = null;
  const push = (e, side, by) => { const before = e[side]; e[side] += by; if (Math.abs(e[side] - before) >= 1) box = e; };
  if (row) push(row, 'scrollLeft', x * w * .014);
  if (!box && y && !view.el.classList.contains('player')) push(inside('.box') || view.el.querySelector('.page') || view.el, 'scrollTop', y * high * .014);
  if (box && Date.now() - lookedAt > 150) { lookedAt = Date.now(); over = document.elementFromPoint(winX, winY) || over; pointed(over); }
  sliding = requestAnimationFrame(slide);
}
let holding = false;
addEventListener('mousedown', e => { const f = e.target.closest('.f'); if (f && f.menu) { hold(f); pressed = null; holding = true; } });
addEventListener('mouseup', () => { clearTimeout(holdTimer); });
addEventListener('click', e => { if (holding && held) { e.stopPropagation(); e.preventDefault(); } holding = held = false; }, true);
// Which signals this TV's remote really sends, told once each: seen on the computer when a button does nothing.
const told = new Set();
addEventListener('keydown', e => { if (e.isTrusted && told.size < 12 && !told.has(e.keyCode)) { told.add(e.keyCode); report('زر من الريموت: ' + e.keyCode + ' ' + e.key); } }, true);

/** A press made on a phone, as if it came from the remote. */
function remotePress(name) {
  if (name === 'home' || name === 'search') { openTab(name); return; }
  if (name === 'play') { if (P) P.toggle(); return; }
  if (name === 'next') { if (P) P.step(1); return; }
  const code = { up: 38, down: 40, left: 37, right: 39, ok: 13, hold: 13, back: 461, rewind: 412, forward: 417 }[name];
  const send = type => { const e = new Event(type, { bubbles: true, cancelable: true }); e.keyCode = code; (document.activeElement || document.body).dispatchEvent(e); };
  send('keydown');
  if (name === 'hold') setTimeout(() => send('keyup'), 750); else send('keyup');
}
async function listen() {
  for (let after = -1; ;) {
    try { const r = await api('button', { after }); after = r.number; r.presses.forEach(remotePress); } catch (e) { after = -1; await new Promise(ok => setTimeout(ok, 3000)); }
  }
}
addEventListener('contextmenu', e => e.preventDefault());

// ---- Choices, and typing a name ----
function choose(title, options) {
  const box = h('div', 'box', h('h2', '', title));
  for (const o of options) box.append(h('div', 'r', key('item' + (o.on ? ' on' : ''), () => back(o.act), h('span', '', o.name), o.on ? icon('check') : null)));
  const el = h('section', 'view sheet', box);
  show({ el, over: true, start: () => box.querySelector('.on') });
}
function field(hint, done) {
  const input = h('input'); input.placeholder = hint; input.tabIndex = -1; input.dir = 'auto'; input.autocomplete = 'off';
  const wrap = h('div', 'f field', icon('search'), input);
  wrap.tabIndex = 0; wrap.input = input;
  wrap.onclick = () => input.focus();
  input.done = () => { go(wrap); done(input.value.trim()); };
  return wrap;
}
function ask(title, value, done) {
  const save = v => back(() => done(v || value));
  const f = field(value, save); f.querySelector('svg').remove();
  const el = h('section', 'view sheet', h('div', 'box', h('h2', '', title), h('div', 'r', f), h('div', 'r', key('btn main', () => save(f.input.value.trim()), T('حفظ', 'Save')))));
  show({ el, over: true });
}

// ---- Cards and lists ----
const clock = s => { s = Math.max(0, Math.floor(s)); const m = Math.floor(s / 60) % 60, hrs = Math.floor(s / 3600), z = n => String(n).padStart(2, '0'); return (hrs ? hrs + ':' + z(m) : m) + ':' + z(s % 60); };
function count(n) {
  if (n >= 1e6) return (n / 1e6).toFixed(1).replace('.0', '') + T(' مليون', 'M');
  if (n >= 1e3) return Math.round(n / 1e3) + T(' ألف', 'K');
  return String(n);
}
function ago(at) {
  if (!(at > 0)) return '';
  const d = Math.floor((Date.now() - at) / 864e5);
  try {
    const f = new Intl.RelativeTimeFormat(T('ar-u-nu-latn', 'en'), { numeric: 'auto' });
    return d < 1 ? f.format(0, 'day') : d < 7 ? f.format(-d, 'day') : d < 31 ? f.format(-Math.floor(d / 7), 'week') : d < 365 ? f.format(-Math.floor(d / 30.5), 'month') : f.format(-Math.floor(d / 365), 'year');
  } catch (e) { return ''; }
}
/** Where the computer hands out pictures: its second port once that has answered. */
let pics = '';
{ const p = document.documentElement.dataset.pics, at = p && location.protocol + '//' + location.hostname + ':' + p; if (at) fetch(at + '/logo.png', { mode: 'no-cors' }).then(() => { pics = at; }).catch(() => {}); }
const small = url => /^\/poster\//.test(url) ? pics + url : /^https?:\/\/[^/]*\.(ytimg|ggpht|dmcdn)\.(com|net)\//.test(url) ? pics + '/pic?w=' + (lib.settings.light || innerWidth * devicePixelRatio < 1500 ? 384 : 576) + '&u=' + encodeURIComponent(url) : url;
// The glow around a tile only comes when the remote rests on it.
{ let timer = 0, lit = null;
  addEventListener('focusin', e => {
    clearTimeout(timer); if (lit) { lit.classList.remove('rest'); lit = null; }
    const t = e.target; if (!t.classList || !t.classList.contains('card')) return;
    timer = setTimeout(() => { if (document.activeElement === t) (lit = t).classList.add('rest'); }, 500);
  }); }
function picture(url) {
  const p = h('span', 'pic');
  if (url) { const i = h('img'); i.loading = 'lazy'; i.decoding = 'async'; i.alt = ''; i.onload = () => i.classList.add('in'); i.onerror = () => { i.onerror = () => i.remove(); i.src = url; }; i.src = small(url); p.append(i); }
  return p;
}
const about = v => [v.views > 0 ? count(v.views) + T(' مشاهدة', ' views') : '', ago(v.at)].filter(Boolean).join(' · ');
/** One of the viewer's own files. */
const own = v => /^mine:/.test(v.url);
/** Resting on a video gets it ready on the computer, so it starts at once. */
let resting = 0;
/** [sure]: it plays next; otherwise the viewer only rests on it. */
const warm = (v, sure) => { if (/youtu/.test(v.url) && (!P || v === P.follow)) api('warm', { url: v.url, sure: sure ? 1 : 0 }).catch(() => {}); };
/** [queue]: the list the video belongs to, played on in its order. */
/** [say]: a line in place of how often and when it was seen. */
function card(v, queue, extra, say) {
  const pic = picture(v.thumb);
  if (v.ep) pic.append(h('span', 'badge ep', T('الحلقة ', 'Episode ') + v.ep));
  if (v.fresh) pic.append(h('span', 'badge new', T('جديد', 'New')));
  if (own(v)) pic.append(icon(v.size ? 'movies' : 'mine'));
  pic.append(own(v) ? h('span', 'badge', v.url.split('.').pop().toUpperCase()) : v.duration > 0 ? h('span', 'badge', clock(v.duration)) : h('span', 'badge live', T('مباشر', 'LIVE')));
  const mark = h('span', 'seen'); pic.append(mark);
  const b = key('card', () => play(v, queue), pic, h('span', 'name', v.title), h('span', 'sub', v.uploader || ''), h('span', 'sub', say || about(v)));
  b.v = v;
  b.mark = () => { const s = seen.get(v.url); mark.style.width = (s ? s.part * 100 : 0) + '%'; };
  b.mark();
  b.menu = () => options(v, extra);
  b.onfocus = () => { clearTimeout(resting); resting = setTimeout(() => { if (document.activeElement === b) warm(v); }, 1000); look(b); };
  b.onblur = () => { clearTimeout(resting); unlook(); };
  return b;
}
const waiting = n => Array.from({ length: n }, () => h('div', 'card wait', h('span', 'pic')));
const strip = items => h('div', 'r strip', ...items);

function options(v, extra) {
  const o = [{ name: T('تشغيل', 'Play'), act: () => play(v) }, { name: T('أضف إلى قائمة', 'Add to a list'), act: () => addTo(v) }];
  if (!own(v) && /حلق[ةه]|episode|\bep\b/i.test(v.title)) o.push({ name: T('كل حلقات المسلسل', 'All episodes'), act: () => openSeries(v) }, ...saving(v));
  if (v.uurl) o.push({ name: T('القناة: ', 'Channel: ') + v.uploader, act: () => openChannel(v.uurl, v.uploader) });
  choose(v.title, o.concat(extra || []));
}
function addTo(v) {
  const added = name => toast(T('أُضيف إلى «' + name + '»', 'Added to “' + name + '”'));
  choose(T('أضف إلى قائمة', 'Add to a list'), [
    ...lib.playlists.map(p => ({ name: p.name, act: () => change('add', { id: p.id, item: v }).then(() => added(p.name)) })),
    { name: T('+ قائمة جديدة', '+ New list'), act: () => newList(v) },
  ]);
}
function newList(v, then) {
  ask(T('اسم القائمة', 'List name'), T('قائمة ', 'List ') + (lib.playlists.length + 1), name =>
    change('createList', { name, item: v }).then(() => { toast(T('أُنشئت «' + name + '»', 'Created “' + name + '”')); if (then) then(); }));
}

/** How many videos stand beside each other. */
const ACROSS = 3;
const rows = (cards, across = ACROSS) => { const all = []; for (let i = 0; i < cards.length; i += across) all.push(h('div', across === ACROSS ? 'r three' : 'r posters', ...cards.slice(i, i + across))); return all; };
/** Videos in rows of three; [load] gives {items, more}, and the rest is read when the viewer comes near the end. */
function grid(host, load, empty, queued, quiet) {
  const box = h('div'), end = h('div', 'note'); host.append(box, end);
  const urls = new Set(), all = [];
  let more = null, busy = false;
  const add = items => {
    for (const v of items) {
      if (urls.has(v.url)) continue;
      urls.add(v.url); all.push(v);
      let row = box.lastElementChild;
      if (!row || row.children.length === ACROSS) box.append(row = h('div', 'r three'));
      row.append(card(v, queued ? all : null));
    }
  };
  const watch = new IntersectionObserver(e => { if (e.some(x => x.isIntersecting)) next(); }, { root: null, rootMargin: '100% 0px' });
  async function next() {
    if (busy || !more) return;
    busy = true;
    try { const r = await api('more', { key: more }); more = r.more; add(r.items); } catch (e) { more = null; }
    busy = false;
    // Still in sight (few new videos): the observer only speaks when that changes.
    if (more && end.getBoundingClientRect().top < innerHeight * 2) next();
  }
  const first = async () => {
    if (!quiet) box.replaceChildren(h('div', 'three', ...waiting(ACROSS)), h('div', 'three', ...waiting(ACROSS))); end.textContent = '';
    try {
      const r = await load();
      if (!box.isConnected) return;
      box.replaceChildren(); add(r.items); more = r.more;
      if (!all.length) end.textContent = empty; else watch.observe(end);
      if (!document.activeElement.closest('.f')) enter(top_());
    } catch (e) {
      box.replaceChildren(h('p', 'note bad', T('لم يصل شيء. السبب: ', 'Nothing arrived. Reason: ') + e.message), h('div', 'r chips', key('btn', first, T('حاول مرة أخرى', 'Try again'))));
    }
  };
  return first();
}
