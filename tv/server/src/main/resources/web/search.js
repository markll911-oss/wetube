'use strict';
// The search screen: a keyboard of its own, suggestions beside it, and results that appear while typing.
const LETTERS = {
  ar: ['ضصثقفغعهخحج', 'شسيبلاتنمكط', 'ئءؤرىةوزظدذ'],
  en: ['qwertyuiop', "asdfghjkl'", 'zxcvbnm-.?'],
  123: ['1234567890', "-/:()&@'\"!", '.,?#+=%*_~'],
};
const kbKind = { get: () => { try { return localStorage.getItem('keyboard'); } catch (e) { return null; } }, set: k => { try { localStorage.setItem('keyboard', k); } catch (e) { /* no storage */ } } };

function search(body, view, words) {
  const filter = {}, tips = h('div', 'tips'), bar = h('div', 'r chips'), page = h('div', 'found'), kb = h('div', 'kb');
  let text = '', q = null, tipsFor = null, kind = LETTERS[kbKind.get()] ? kbKind.get() : english ? 'en' : 'ar', soon = 0, later_ = 0, asked = 0;
  const shown = h('span', 'typed'), box = h('div', 'typing', icon('search'), shown);
  box.onclick = () => { if (!input) go(kb.querySelector('.go')); };
  const mic = key('round', talk, icon('mic')); mic.setAttribute('aria-label', T('بحث بالصوت', 'Voice search'));
  body.append(h('div', 'r top', mic, box), h('div', 'desk', tips, kb), bar, page);
  bar.style.display = 'none';

  // ---- The keyboard ----
  const letter = c => key('k', () => type(c), c);
  function draw() {
    const wide = (name, cls, act, label) => { const k = key('k ' + cls, act, name); if (label) k.setAttribute('aria-label', label); return k; };
    const turn = to => () => { kind = to; if (to !== '123') kbKind.set(to); draw(); go(kb.querySelector('.kind')); };
    const other = kind === 'ar' ? 'en' : 'ar', name = { ar: 'عربي', en: 'ABC', 123: '123' };
    kb.replaceChildren(...LETTERS[kind].map(l => { const r = h('div', 'r krow', ...[...l].map(letter)); r.dir = kind === 'ar' ? 'rtl' : 'ltr'; return r; }),
      h('div', 'r krow', wide(name[other], 'half kind', turn(other)), wide(name[kind === '123' ? kbKind.get() === 'en' ? 'en' : 'ar' : '123'], 'half', turn(kind === '123' ? kbKind.get() === 'en' ? 'en' : 'ar' : '123')),
        wide(T('مسافة', 'Space'), 'space', () => type(' ')), wide(icon('erase'), 'half', () => set([...text].slice(0, -1).join('')), T('حذف حرف', 'Delete a letter')), wide(T('مسح', 'Clear'), 'half', () => set('')), wide(T('بحث', 'Search'), 'go', () => run(text))));
    // Holding a letter must not open anything, and "123" next to itself would say nothing.
    if (kind === '123') kb.querySelector('.kind').remove(), kb.lastElementChild.prepend(wide(name.ar, 'half kind', turn('ar'))), kb.lastElementChild.children[1].replaceWith(wide(name.en, 'half', turn('en')));
  }
  function type(c) { if (text.length < 80) set(c === ' ' && (!text || text.endsWith(' ')) ? text : text + c); }
  function set(t) {
    text = t; echo();
    clearTimeout(soon); clearTimeout(later_);
    if (!t.trim()) { past(); q = null; asked++; page.replaceChildren(); bar.style.display = 'none'; return; }
    soon = setTimeout(suggest, 250);
    // Results while typing, once the letters pause, so YouTube is not asked for each of them.
    if (t.trim().length > 2) later_ = setTimeout(() => find(t.trim()), 1500);
  }
  const echo = () => { shown.textContent = text || T('ابحث في يوتيوب', 'Search YouTube'); shown.classList.toggle('none', !text); };

  // ---- Beside it ----
  async function suggest() {
    const t = text.trim();
    const r = await api('suggest', { q: t }).catch(() => ({ items: [] }));
    if (text.trim() !== t || tips.contains(document.activeElement)) return;
    tipsFor = t; tips.replaceChildren(...r.items.slice(0, 6).map(s => tip('search', s)));
  }
  function tip(kind, s, more) { return h('div', 'r tip', key('item', () => run(s), icon(kind), h('span', '', s)), more); }
  /** What was searched for before, newest first. */
  function past() {
    tipsFor = null;
    if (!lib.searches.length) { tips.replaceChildren(h('p', 'note', T('اكتب، أو اضغط المايك وتكلّم.', 'Type, or press the microphone and speak.'))); return; }
    const redraw = () => { past(); go(tips.querySelector('.f') || kb.querySelector('.f')); };
    tips.replaceChildren(...lib.searches.slice(0, 5).map(s => { const x = key('item x', () => change('forget', { text: s }).then(redraw), icon('close')); x.setAttribute('aria-label', T('إزالة', 'Remove')); return tip('again', s, x); }),
      h('div', 'r tip', key('item small', () => change('forget', {}).then(redraw), T('مسح عمليات البحث', 'Clear searches'))));
  }

  // ---- Results ----
  /** A search the viewer decided on: kept in the list, and the results get the focus. */
  async function run(t) {
    t = t.trim();
    if (!t) return;
    clearTimeout(soon); clearTimeout(later_);
    text = t; echo();
    const at = kb.querySelector('.go'); go(at);
    change('searched', { text: t });
    if (tipsFor !== t) suggest();
    await find(t);
    if (top_() === view && document.activeElement === at && q === t) { const c = page.querySelector('.card:not(.wait)'); if (c) go(c, true); }
  }
  async function find(t, again) {
    if (t === q && !again) return coming;
    q = t; const me = ++asked;
    const fresh = h('div'), old = page.firstElementChild;
    // The results before stay in sight until these arrive.
    page.append(fresh); bar.style.display = '';
    bar.replaceChildren(...FILTERS.map(([id, ar, en, all]) => {
      const now = all.find(o => o[0] === (filter[id] || ''));
      return key('chip' + (now[0] ? ' on' : ''), () => choose(T(ar, en), all.map(o => ({ name: T(o[1], o[2]), on: o === now, act: () => { if (o[0]) filter[id] = o[0]; else delete filter[id]; find(q, true); go(bar.children[FILTERS.findIndex(x => x[0] === id)]); } }))), now[0] ? T(now[1], now[2]) : T(ar, en));
    }));
    coming = results(fresh, t, filter, !!old);
    await coming;
    if (me === asked) page.replaceChildren(fresh); else fresh.remove();
    return me === asked;
  }
  let coming = null;
  // Choosing one of the results also means this search was wanted.
  page.addEventListener('click', () => { if (q && lib.searches[0] !== q) change('searched', { text: q }); }, true);

  // ---- The microphone ----
  /**
   * What is said appears in the search bar itself. A page cannot hear the remote's microphone; the TV's own keyboard
   * can, with its microphone key, and writes what it hears into the box that has the focus.
   */
  let input = null, stop = () => {};
  /** Where the microphone key of the TV's keyboard stands, as parts of the screen; measured on photos of a webOS Hub 22 TV. */
  const KEY = { x: 1538 / 1920, y: 843 / 1080 }, STEP = 12;
  const misses = n => { try { if (n != null) localStorage.setItem('micmiss', n); return +localStorage.getItem('micmiss') || 0; } catch (e) { return 0; } };
  /**
   * Presses that key for the viewer. The computer moves the pointer, and the page watches where it goes: only above
   * the keyboard, so how far one step carries is measured there and the rest of the way down is counted.
   * True once the key was clicked. [on]: false as soon as the viewer does something else.
   */
  async function pressKey(on, step) {
    let at = null, seenAt = 0;
    const watch = e => { at = [e.clientX, e.clientY]; seenAt++; };
    const send = (dx, dy, times, click) => api('pointer', null, { dx: dx * STEP, dy: dy * STEP, times, click: !!click }).then(r => r.ok, () => false);
    // Null when the pointer did not show: then nothing is clicked.
    const go_ = async (dx, dy, times) => { const n = seenAt; if (!on() || !await send(dx, dy, times)) return null; await pause(250); return on() && seenAt > n ? at : null; };
    addEventListener('mousemove', watch, true);
    try {
      // Twice, for a pointer that already rests at the top edge.
      if (!await go_(0, -1, 100) && !await go_(1, 1, 10)) return step('nopointer'), false;
      const w = innerWidth, high = innerHeight, a = at, b = await go_(a[0] < w / 2 ? 1 : -1, 1, 8);
      if (!b) return step('lost'), false;
      let gx = Math.abs(b[0] - a[0]) / 8, gy = (b[1] - a[1]) / 8;
      if (!(gx > .5 && gy > .5 && gx < 80 && gy < 80)) return step('odd' + gx.toFixed(1) + '/' + gy.toFixed(1)), false;
      // To the key's column, at a third of the height.
      for (let i = 0; i < 5; i++) {
        const dx = KEY.x * w - at[0], dy = high / 3 - at[1], nx = Math.round(Math.abs(dx) / gx), ny = Math.round(Math.abs(dy) / gy);
        if (Math.abs(dx) < Math.max(gx, w * .02) && Math.abs(dy) < high * .1) break;
        if (nx) { const from = at[0]; if (!await go_(Math.sign(dx), 0, nx)) return step('lost'), false; if (nx > 8) gx = Math.max(.5, Math.abs(at[0] - from) / nx); }
        if (ny) { const from = at[1]; if (!await go_(0, Math.sign(dy), ny)) return step('lost'), false; if (ny > 8) gy = Math.max(.5, Math.abs(at[1] - from) / ny); }
      }
      if (Math.abs(KEY.x * w - at[0]) > w * .035) return step('off'), false;
      step('from' + Math.round(at[0]) + ',' + Math.round(at[1]) + '/' + gy.toFixed(1));
      if (!on() || !await send(0, 1, Math.round((KEY.y * high - at[1]) / gy), true)) return false;
      step('clicked');
      return true;
    } finally { removeEventListener('mousemove', watch, true); }
  }
  function talk() {
    if (input) { input.focus(); return; }
    const me = input = h('input'), began = Date.now(), steps = [];
    me.autocomplete = 'off'; me.dir = 'auto'; me.tabIndex = -1; me.placeholder = T('اختر المايك في لوحة التلفاز وتكلّم', 'Choose the microphone on the TV’s keyboard and speak');
    clearTimeout(soon); clearTimeout(later_);
    box.append(me); box.classList.add('listening'); mic.classList.add('hot');
    // The keyboard closes while the TV listens and opens again after it (LG: keyboardStateChange). The box must keep
    // the focus all that time, or the words are lost; so OK opens the keyboard only when it has been closed for a while.
    let open = false, since = began, last = '', spoken = 0, mine = 0;
    const step = s => { if (steps.length < 40) steps.push(s + '@' + ((Date.now() - began) / 1000).toFixed(1)); };
    let shown_ = null; const keyboard = new Promise(ok => shown_ = ok);
    const state = e => { open = !!(e.detail && e.detail.visibility); since = Date.now(); step(open ? 'open' : 'closed'); if (open) shown_(); else if (mine) misses(0); };
    document.addEventListener('keyboardStateChange', state);
    for (const n of ['focus', 'blur', 'compositionstart', 'compositionend']) me.addEventListener(n, () => step(n));
    me.addEventListener('keydown', e => step('key' + e.keyCode));
    const heard = () => {
      const now = me.value, jump = now.length - last.length > 2;
      if (now === last) return;
      // One letter right after the click: another key was hit.
      if (mine && Date.now() - mine < 2500 && !last && now.length === 1) { misses(misses() + 1); mine = 0; me.value = ''; step('wrongkey'); return; }
      last = text = now; step('text' + now.length);
      if (now.trim()) suggest();
      // Speech arrives many letters at once and needs no press after it; typed letters wait for Enter.
      const talked = jump || spoken; clearTimeout(spoken); spoken = 0;
      if (talked && now.trim().length > 1) spoken = setTimeout(() => { if (input === me) { stop(); run(text); } }, 1200);
    };
    me.addEventListener('input', heard);
    // Words can also be put in the box without the page being told.
    const look = setInterval(heard, 400);
    stop = () => {
      stop = () => {}; input = view.quit = null;
      clearInterval(look); clearTimeout(spoken); document.removeEventListener('keyboardStateChange', state);
      box.classList.remove('listening'); mic.classList.remove('hot'); me.remove(); echo();
      report('البحث بالصوت: ' + steps.join(' '));
    };
    view.quit = () => { stop(); go(mic); };
    view.talkKey = k => {
      if (k === 13 && me.value.trim()) { text = me.value; stop(); run(text); return true; }
      if (k === 13) { if (document.activeElement !== me) me.focus(); else if (!open && Date.now() - since > 15000) { me.blur(); setTimeout(() => { if (input === me) me.focus(); }, 60); } return true; }
      if (k === 38 || k === 40) { view.quit(); return true; }
      return true;
    };
    me.focus();
    // After two wrong keys in a row the viewer presses it, as before.
    if (misses() >= 2) return;
    (async () => {
      await Promise.race([keyboard, pause(1500)]); await pause(500);
      const on = () => input === me && !me.value && document.activeElement === me;
      if (on() && await pressKey(on, step)) { mine = Date.now(); if (input === me) me.placeholder = T('تكلّم الآن، ثم اختر كلامك بزر OK', 'Speak now, then choose your words with OK'); }
    })();
  }
  // Going anywhere else on the screen ends it.
  view.el.addEventListener('focusin', e => { if (input && e.target !== input) stop(); });
  view.close = () => stop();

  // ---- The remote: suggestions stand beside the keyboard, so left and right cross over ----
  view.onKey = (k, e) => {
    // Letters and the cursor belong to the box while it listens.
    if (input) return [13, 38, 40].includes(k) && view.talkKey(k);
    const at = document.activeElement && document.activeElement.closest('.f');
    // A keyboard plugged into the TV.
    if (e && e.isTrusted && e.key && e.key.length === 1 && e.key !== ' ' && !e.ctrlKey && !e.altKey) { type(e.key); return true; }
    if (!at || k < 37 || k > 40) return false;
    const row = at.closest('.r'), out = k === (english ? 39 : 37), inside = k === (english ? 37 : 39);
    const a = at.getBoundingClientRect(), edge = left => !stops(row).some(x => x !== at && (left ? x.getBoundingClientRect().left < a.left - 2 : x.getBoundingClientRect().left > a.left + 2));
    const near = host => stops(host).filter(x => !x.classList.contains('x')).map(x => { const b = x.getBoundingClientRect(); return [Math.abs(b.top + b.height / 2 - a.top - a.height / 2) * 4 + Math.abs(b.left - a.left), x]; }).sort((x, y) => x[0] - y[0]).map(x => x[1])[0];
    const below = () => stops(bar)[0] || page.querySelector('.f');
    if (kb.contains(at)) {
      if ((k === 37 || k === 39) && edge(k === 37)) { const to = out && near(tips); if (to) go(to); else if (!out && !e.repeat) toRail(view, at); return true; }
      if (k === 38 && row === kb.firstElementChild) { go(mic); return true; }
      if (k === 40 && row === kb.lastElementChild) { const b = below(); if (b) go(b, true); return true; }
    } else if (tips.contains(at)) {
      if (inside && edge(k === 37)) { go(near(kb)); return true; }
      if (k === 38 && row === tips.querySelector('.r')) { go(mic); return true; }
      if (k === 40 && row === tips.lastElementChild) { const b = below(); if (b) go(b, true); return true; }
    } else if (at === mic) {
      if (k === 40) go(first()); else if (inside && !(e && e.repeat)) toRail(view, at);
      return true;
    } else if (k === 38 && (row === bar || (row === page.querySelector('.r') && !stops(bar).length))) { go(kb.querySelector('.go'), true); return true; }
    return false;
  };
  const first = () => kb.children[1].children[Math.floor(kb.children[1].children.length / 2)];

  draw(); view.start = first; view.talk = talk;
  if (words === VOICE) { past(); enter(view); talk(); } else if (words) { echo(); run(words); } else { echo(); past(); }
}
