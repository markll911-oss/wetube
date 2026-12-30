'use strict';
// The player: DASH or HLS through Shaka, plain MP4 or the TV's own HLS when that fails.
let P = null;
/** Height a video starts with (the same as in Media.kt), and how long it plays before the picture gets better. */
const START = 480, SETTLED = 8;
const QUALITIES = [0, 1080, 720, 480, 360];
const qualityName = q => q ? '\u2066' + q + 'p\u2069' : T('تلقائي', 'Auto');
const played = new Set();
const reason = e => e && e.code && e.category ? 'shaka ' + e.code + ' ' + JSON.stringify(e.data || []).slice(0, 160) : String(e && e.message || e);

function play(v, queue) {
  if (P) { P.queue = queue || null; P.start(v); back2player(); return; }
  // The one that runs in the frame grows and goes on; for any other its player is used, as it is ready.
  const m = M; M = null;
  if (m && m.tile && m.item && m.item.url === v.url) { m.grow(queue); return; }
  if (m) m.item = null; // a look leaves no stopping place behind
  P = m || new Player(null);
  P.queue = queue || null; P.full();
  show(P.view);
  P.start(v);
}

// ---- A look at the video inside its frame, while the viewer rests on it ----
/** The player of that look. It is the real one, only small, so opening the video loads nothing again. */
let M = null, drawnAt = 0, looking = 0, looks = [];
/** Rested on [tile] for a while: its video starts there. Not too many a minute, because YouTube blocks a home that asks for too much. */
function look(tile) {
  clearTimeout(looking);
  if (P || lib.settings.light || lib.settings.preview === 'off' || !(tile.v.duration > 0) || !/youtu/.test(tile.v.url)) return;
  looking = setTimeout(() => {
    const now = Date.now(); looks = looks.filter(t => now - t < 36e5);
    if (P || document.activeElement !== tile || document.getElementById('splash') || looks.length >= 40 || looks.filter(t => now - t < 6e4).length >= 5) return;
    looks.push(now);
    M = M || new Player(null); M.peek(tile);
  }, 1600);
}
/** The viewer moved on: gone at once, and tidied up once the remote rests, so the next press need not wait. */
function unlook() {
  clearTimeout(looking);
  if (!M || !M.tile) return;
  const m = M; if (m.v.currentTime > 0 && Date.now() - drawnAt > 6e4) { drawnAt = Date.now(); report('المعاينة · ' + m.v.videoHeight + 'p · ' + m.drops()); }
  m.tile = null; m.view.el.classList.remove('on'); m.v.pause();
  looking = setTimeout(() => { if (M === m && !m.tile) m.stop(); }, 400);
}
/** Closes what was opened above the player, such as the channel. */
function back2player() { const n = stack.length - stack.indexOf(P.view) - 1; if (n > 0) history.go(-n); }

/** Seconds before the end at which the next video is offered. */
const SOON = 15;
/** Shorter ones, such as songs, run on without a word. */
let LONG = 600;
class Player {
  constructor(queue) {
    this.queue = queue; this.run = 0; this.shaka = null; this.saved = 0;
    const v = this.v = h('video'); v.setAttribute('playsinline', '');
    this.title = h('div', 'title'); this.sub = h('div', 'sub'); this.over = h('div', 'over', this.title, this.sub); this.mid = h('div', 'mid'); this.words = h('div', 'cues');
    this.cover = h('div', 'cover'); this.cues = []; this.ahead = [];
    this.now = h('span'); this.len = h('span'); this.done = h('i');
    this.line = key('line', () => this.toggle(), this.done);
    this.pp = key('btn ring big', () => this.toggle(), icon('pause'));
    const b = (name, act, i) => { const k = key(i ? 'btn ring' : 'btn', act, i ? icon(i) : name); k.setAttribute('aria-label', name); k.dir = 'auto'; return k; };
    this.prev = b(T('السابق', 'Previous'), () => this.step(-1), 'prev');
    this.next = b(T('التالي', 'Next'), () => this.step(1), 'next');
    this.eps = b(T('كل الحلقات', 'All episodes'), () => this.leave(() => openSeries(this.item)));
    this.chan = key('btn chan', () => this.leave(() => openChannel(this.item.uurl, this.item.uploader))); this.chan.dir = 'auto';
    this.join = key('btn', () => this.subscribe());
    this.cc = b(T('الترجمة', 'Captions'), () => this.captions(), 'cc'); this.hd = b(T('الجودة', 'Quality'), () => this.quality());
    // From the channel at the side a reader begins on, to the settings at the other.
    const about = [this.chan, this.join, this.eps], sets = [b(T('أضف إلى قائمة', 'Add to a list'), () => addTo(this.item), 'add'), this.cc, this.hd];
    this.keys = h('div', 'r keys', h('div', 'side', ...(english ? about : sets.reverse())), h('div', 'centre', this.prev, this.pp, this.next), h('div', 'side end', ...(english ? sets : about.reverse())));
    const time = h('div', 'r time', this.now, this.line, this.len);
    // The keys that play stand as on any player, in Arabic too.
    time.dir = this.keys.dir = 'ltr';
    this.strip = strip([]); this.upnext = h('div', 'upnext');
    this.panel = h('div', 'panel', time, this.keys, this.upnext, this.strip);
    this.panel.addEventListener('focusin', e => this.panel.classList.toggle('more', this.strip.contains(e.target)));
    this.bar = h('i', 'bar'); this.small = false; this.tile = null;
    const el = h('section', 'view player', v, this.cover, this.mid, this.words, this.over, this.panel, this.bar);
    el.onmousemove = () => this.wake();
    v.onclick = () => this.toggle();
    this.line.onmousedown = e => { const r = this.line.getBoundingClientRect(); if (v.duration && isFinite(v.duration)) { v.currentTime = (e.clientX - r.left) / r.width * v.duration; e.stopPropagation(); } };
    v.addEventListener('timeupdate', () => this.tick());
    v.addEventListener('ended', () => this.ended());
    v.addEventListener('playing', () => {
      this.mid.textContent = ''; el.classList.remove('loading'); this.cover.style.backgroundImage = ''; this.icons();
      // The line to YouTube is the video's until it runs.
      if (this.small) { if (this.tile) { this.fit(); el.classList.add('on'); } return; }
      if (this.beside) { const f = this.beside; this.beside = null; setTimeout(f, 2500); }
      if (this.asked) { report('بدأ بعد ' + (Date.now() - this.asked) + 'ms · ' + this.mode); this.asked = 0; }
    });
    v.addEventListener('resize', () => this.label());
    v.addEventListener('pause', () => { this.icons(); this.save(); });
    v.addEventListener('waiting', () => {
      if (v.ended || this.small) return;
      el.classList.add('loading');
      if (this.told && !v.seeking) report('توقف للتحميل عند ' + clock(v.currentTime) + ' · ' + v.videoHeight + 'p');
      // The better picture came too slowly: one step down, and no higher in this video.
      if (this.raised && !v.seeking && Date.now() - (this.seekAt || 0) > 5000) this.lower();
    });
    v.addEventListener('error', () => { if (v.error && !this.shaka && v.getAttribute('src')) this.failed(v.error, this.run); });
    this.view = { el, start: () => this.line, onKey: k => this.onKey(k), onBack: () => this.onBack(), again: () => { this.wake(); v.play().catch(() => {}); }, close: () => {
      P = null;
      // The screen below shows how far this video got, once that is saved.
      this.save().then(() => { const t = top_(); if (t && !t.over && this.view !== t) refresh(t, document.activeElement); });
      this.stop().then(() => this.unload());
    } };
  }

  /** Plays in [tile]'s picture. */
  peek(tile) {
    const el = this.view.el;
    this.small = true; this.tile = tile; el.classList.add('mini'); el.classList.remove('on');
    if (!el.isConnected) document.getElementById('views').append(el);
    this.v.muted = lib.settings.preview === 'mute'; this.bar.style.width = 0;
    this.start(tile.v);
  }
  /** Pictures the TV had no time to show, for the log. */
  drops() { const q = this.v.getVideoPlaybackQuality ? this.v.getVideoPlaybackQuality() : {}; return 'dropped ' + q.droppedVideoFrames + '/' + q.totalVideoFrames; }
  /** Exactly over the picture, also after rows above it came in. */
  fit() {
    const r = this.tile.querySelector('.pic').getBoundingClientRect(), s = this.view.el.style, to = [r.left, r.top, r.width, r.height].map(n => Math.round(n) + 'px');
    if (s.left !== to[0] || s.top !== to[1] || s.width !== to[2]) [s.left, s.top, s.width, s.height] = to;
  }
  full() {
    const el = this.view.el;
    this.small = false; this.tile = null; el.classList.remove('mini', 'on'); el.style.cssText = ''; this.v.muted = false;
  }
  /** From the frame to the whole screen, going on where it is. */
  grow(queue) {
    this.queue = queue || null; if (this.place() < 0) this.queue = null;
    this.full(); P = this; show(this.view);
    this.saved = this.v.currentTime;
    if (!this.known) return; // still on its way: the rest comes as for any video
    this.settle(this.known);
    if (this.beside) { const f = this.beside; this.beside = null; setTimeout(f, 1500); }
    this.label(); this.icons();
  }
  /** What a video opened by the viewer brings along; not for a look. */
  settle(r) {
    played.add(this.item.url);
    this.buttons(this.ahead.length ? this.ahead : r.related, r.episode);
    this.caption();
    change('watched', { item: this.item }).catch(() => {});
  }

  icons() { this.pp.replaceChildren(icon(this.v.paused ? 'play' : 'pause')); this.wake(); }
  wake() {
    if (this.small) return;
    this.view.el.classList.remove('idle'); clearTimeout(this.sleep);
    this.sleep = setTimeout(() => { if (this.v.paused || this.panel.classList.contains('more') || this.after && !this.early) return; this.view.el.classList.add('idle'); if (this.after) this.after.querySelector('.btn').focus(); }, 5000);
  }
  leave(then) { this.v.pause(); then(); }

  async stop() {
    this.run++; this.save(); clearTimeout(this.sleep); clearInterval(this.count); clearInterval(this.talk); clearTimeout(this.seekTimer);
    this.cues = []; this.words.textContent = '';
    if (this.after) { this.after.remove(); this.after = null; }
    this.to = null;
    this.v.pause();
    // The library's player stays for the next video: making a new one each time is slow on a TV.
    if (this.shaka) await this.shaka.unload().catch(() => {}); else if (this.v.getAttribute('src')) await this.unload();
  }
  async unload() {
    const s = this.shaka; this.shaka = this.making = null;
    if (s) await s.destroy().catch(() => {});
    this.v.removeAttribute('src'); this.v.load();
  }

  /** Plays [item]. [at]: go on from this second, after YouTube stopped answering part-way. */
  async start(item, at) {
    // Seen at once: the next video's name and picture, before anything is loaded.
    const mine = this.run + 1;
    this.view.el.classList.add('loading'); this.broken = false;
    if (!at) { this.asked = Date.now(); this.cover.style.backgroundImage = item.thumb ? 'url("' + small(item.thumb) + '")' : ''; }
    this.mid.textContent = ''; this.title.textContent = item.title; this.beside = null;
    await this.stop();
    const me = this.run, v = this.v;
    if (me !== mine) return;
    if (!at) { this.retries = 0; this.minute = 0; this.told = false; }
    this.item = item; this.known = null; if (this.place() < 0) this.queue = null;
    const i = this.ahead.findIndex(x => x.url === item.url); this.ahead = i < 0 ? [] : this.ahead.slice(i + 1);
    this.after = null; this.early = this.declined = this.music = false; this.follow = undefined; this.missing = 0; this.heated = false; this.live = false;
    this.missed = 0; this.title.textContent = item.title; this.sub.textContent = item.uploader || '';
    if (!at) { this.done.style.width = 0; this.now.textContent = this.len.textContent = ''; }
    if (!this.small) this.buttons(this.ahead);
    this.label(); this.wake();
    if (top_() === this.view && !at) this.line.focus();
    // The player gets ready while the computer asks YouTube.
    this.create().catch(() => {});
    let r;
    try { r = await api('play', null, { item, again: !!at, look: this.small }); } catch (e) { if (me === this.run) this.stopped(e); return; }
    if (me !== this.run) return;
    this.item = item = r.item; this.live = !!r.live; this.music = r.music; this.known = r;
    this.title.textContent = item.title;
    this.sub.textContent = [item.uploader && '\u2068' + item.uploader + '\u2069', item.views > 0 ? count(item.views) + T(' مشاهدة', ' views') : '', ago(item.at), r.source === 'YouTube' ? '' : r.source].filter(Boolean).join(' · ');
    this.episode = r.episode;
    if (r.short) this.beside = () => this.rest(me);
    if (!this.small && !at) this.settle(r); else if (!this.small) { this.buttons(this.ahead.length ? this.ahead : r.related, r.episode); this.caption(); }
    const s = seen.get(item.url), from = at || (!this.live && s && s.part < 1 && s.pos > 5000 ? s.pos / 1000 : 0);
    if (from && !at && !this.small) toast(T('متابعة من ', 'Continuing from ') + clock(from));
    const ways = [];
    if (r.mpd) ways.push(['dash', () => this.load(r.mpd, 'application/dash+xml', from, me)]);
    if (r.hls) ways.push(['hls', () => this.load(r.hls, 'application/x-mpegurl', from, me)], ['hls-tv', () => this.plain(r.hls, from)]);
    if (r.mp4) ways.push(['mp4', () => this.plain(r.mp4, from)]);
    for (let i = 0; i < ways.length; i++) {
      this.mode = ways[i][0];
      try { await ways[i][1](); if (me === this.run) await this.begin(); return; } catch (e) {
        if (me !== this.run) return;
        if (e.name === 'NotAllowedError') { this.mid.textContent = T('اضغط OK للتشغيل', 'Press OK to play'); return; }
        if (i === ways.length - 1) { this.failed(e, me); return; }
        report('فشل ' + this.mode + ' ويُجرَّب غيره · ' + reason(e));
        await this.unload();
      }
    }
  }
  /** What is shown beside the video comes after it, so nobody waits for it. */
  async rest(me) {
    let r;
    try { r = await api('details', null, { item: this.item }); } catch (e) { return; }
    if (me !== this.run) return;
    this.item = r.item; this.music = r.music; this.title.textContent = r.item.title;
    this.sub.textContent = [r.item.uploader && '\u2068' + r.item.uploader + '\u2069', r.item.views > 0 ? count(r.item.views) + T(' مشاهدة', ' views') : '', ago(r.item.at)].filter(Boolean).join(' · ');
    if (!this.ahead.length && !this.queue && !this.strip.contains(document.activeElement)) this.buttons(r.related, this.episode);
    else this.channel();
  }
  /** Before the first press of a key, a browser may refuse sound: a look then runs without it, rather than not at all. */
  async begin() {
    try { await this.v.play(); } catch (e) {
      if (!this.small || this.v.muted || e.name !== 'NotAllowedError') throw e;
      this.v.muted = true; await this.v.play();
    }
  }
  async load(url, type, from, me) {
    await this.create();
    if (me !== this.run) return;
    // The computer already holds the beginning in this height. Little is loaded in it, so the better one is seen soon after.
    this.raised = false; this.from = null; this.ceiling = Infinity;
    this.shaka.configure({ abr: { enabled: true, restrictions: { maxHeight: Math.min(START, lib.settings.quality || START) } }, streaming: { bufferingGoal: 12 } });
    await this.shaka.load(url, from || null, type);
    this.label();
  }
  create() { return this.making = this.making || this.make().catch(e => { this.making = null; throw e; }); }
  async make() {
    await needShaka();
    if (!window.shaka || !shaka.Player.isBrowserSupported()) throw new Error('MSE not supported');
    if (P !== this && M !== this) throw new Error('closed');
    shaka.polyfill.installAll();
    const s = this.shaka = new shaka.Player();
    // The helper is on the home network: start with a good picture, and hold half a minute ready.
    s.configure({ abr: { defaultBandwidthEstimate: 6e6, useNetworkInformation: false, switchInterval: 8, bandwidthUpgradeTarget: .7 }, streaming: { bufferingGoal: 30, rebufferingGoal: .5, bufferBehind: 30 } });
    await s.attach(this.v);
    s.addEventListener('error', e => {
      if (this.shaka !== s || e.detail.severity !== 2) return;
      // One missing piece of a broadcast is no reason to stop: the player asks again by itself.
      if (this.live && [1001, 1002, 1003].includes(e.detail.code) && this.v.currentTime > 0 && ++this.missed < 6) return;
      this.failed(e.detail, this.run);
    });
    for (const change of ['adaptation', 'variantchanged']) s.addEventListener(change, () => this.label());
  }
  async plain(url, from) {
    const v = this.v;
    if (this.shaka) await this.unload();
    return new Promise((ok, no) => {
      v.onloadedmetadata = () => { if (from) v.currentTime = from; ok(); };
      v.onerror = () => no(v.error || new Error('video'));
      v.src = url;
    }).finally(() => { v.onloadedmetadata = v.onerror = null; });
  }

  failed(e, me) {
    if (me !== this.run) return;
    if (this.small) { this.run++; this.unload(); this.stopped(e); return; }
    const at = this.v.currentTime, text = reason(e);
    if (this.retries < 3 && (at > 1 || this.retries === 0)) {
      this.retries++;
      report('انقطع البث وتُعاد المحاولة عند ' + clock(at) + ' · ' + this.mode + ' · ' + text);
      this.start(this.item, this.live ? .01 : Math.max(at, .01));
    } else { this.run++; this.unload(); this.stopped(e); }
  }
  stopped(e) {
    // A look that does not come leaves the picture as it was.
    if (this.small) { report('لم تبدأ المعاينة · ' + reason(e)); this.view.el.classList.remove('on'); this.tile = null; return; }
    this.broken = true; this.view.el.classList.remove('loading');
    this.now.textContent = this.len.textContent = ''; this.done.style.width = 0; this.pp.replaceChildren(icon('play'));
    // The address and headers of a refused piece are for the log; the viewer sees what happened and what to do.
    const code = e && e.code === 1001 && ((e.data || []).join(' ').match(/HTTP (\d+)/) || [])[1];
    const unread = own(this.item) && e && (e.code === 3 || e.code === 4) && !e.category;
    const bot = /LOGIN_REQUIRED|not a bot/i.test(reason(e));
    const mine = (reason(e).match(/ACCOUNT_[A-Z_]+/) || [])[0];
    this.mid.textContent = mine === 'ACCOUNT_SIGNED_OUT' ? T('انتهى الدخول بحساب يوتيوب. ادخل من جديد من صفحة WeTube على الكمبيوتر.', 'The YouTube sign-in has ended. Sign in again on the WeTube page on the computer.')
      : mine ? T('لم يعطِ يوتيوب هذا الفيديو لحسابك أيضًا. اضغط OK للمحاولة مرة أخرى.', 'YouTube did not give this video to your account either. Press OK to try again.')
      : bot ? T('أوقف يوتيوب المشاهدة من شبكة البيت مؤقتًا. اترك WeTube بضع ساعات ثم اضغط OK للمحاولة، أو ادخل بحساب يوتيوب من صفحة WeTube على الكمبيوتر.', 'YouTube has paused watching from your home network for now. Leave WeTube for a few hours, then press OK to try again, or sign in to YouTube on the WeTube page on the computer.') : unread ? T('التلفاز لا يدعم صيغة هذا الملف. الأضمن MP4 بترميز H.264 وصوت AAC.', 'The TV does not support this file’s format. MP4 with H.264 and AAC is the safest.') : code ? T('رفض يوتيوب هذا الفيديو الآن (' + code + '). اضغط OK للمحاولة مرة أخرى.', 'YouTube refused this video just now (' + code + '). Press OK to try again.') : T('لم يعمل الفيديو. السبب: ', 'The video did not play. Reason: ') + reason(e);
    report('توقف التشغيل · ' + (this.mode || '') + ' · ' + this.item.url + ' · ' + reason(e));
    this.wake();
  }

  buttons(related, episode) {
    const i = this.place();
    this.prev.style.display = i > 0 ? '' : 'none';
    this.eps.style.display = episode ? '' : 'none';
    this.channel();
    const list = this.queue && this.queue.length > 1 ? this.queue : related;
    this.upnext.textContent = list.length ? (this.queue ? T('القائمة', 'The list') : T('التالي', 'Up next')) : '';
    this.strip.replaceChildren(...(this.queue ? list.slice(Math.max(0, i - 3), i + 40) : list).map(v => card(v, this.queue)));
    this.strip.last = [...this.strip.children].find(c => c.v.url === this.item.url);
  }
  channel() {
    const url = this.item.uurl;
    this.chan.style.display = this.join.style.display = url ? '' : 'none';
    this.chan.replaceChildren(h('span', '', this.item.uploader || T('القناة', 'Channel')));
    this.join.textContent = lib.subs.some(s => s.url === url) ? T('مشترك', 'Subscribed') : T('اشتراك', 'Subscribe');
  }
  async subscribe() {
    const { uurl: url, uploader: name } = this.item, had = lib.subs.find(s => s.url === url);
    // The channel itself is asked for its picture, shown with the subscriptions.
    const channel = had || (await api('channel', { url }).catch(() => ({}))).channel || { url, name, avatar: '' };
    try { await change('subscribe', { channel }); } catch (e) { return; }
    if (this.item) this.channel();
    toast(had ? T('أُلغي الاشتراك', 'Unsubscribed') : T('اشتركت في ', 'Subscribed to ') + name);
  }
  place() { return this.queue ? this.queue.findIndex(v => v.url === this.item.url) : -1; }

  tick() {
    const v = this.v, t = v.currentTime;
    if (this.small) {
      if (!this.tile) return;
      if (!this.tile.isConnected || document.activeElement !== this.tile) { unlook(); return; }
      this.fit();
      const far = v.duration ? Math.round(t / v.duration * 100) + '%' : '0%'; if (this.bar.style.width !== far) this.bar.style.width = far; // each change is drawn anew
      return;
    }
    if (!this.to && (!this.after || this.early)) this.draw(t);
    this.soon(v.duration - t);
    if (Math.abs(t - this.saved) > 15) this.save();
    const minute = Math.floor(t / 60);
    if (!this.told && t > 5) {
      this.told = true; this.minute = minute;
      report('الفيديو يعمل · ' + this.mode + ' ' + v.videoHeight + 'p · ' + this.drops());
    } else if (this.told && minute > this.minute) { this.minute = minute; report('يعمل حتى الدقيقة ' + minute + ' · ' + this.mode + ' ' + v.videoHeight + 'p · ' + this.drops()); }
    if (this.missed && t - this.saved > 10) this.missed = 0;
    if (this.shaka && !this.raised) this.raise(t);
    // Looked up early, so it can start as soon as this one ends.
    if (t > 5 && this.follow === undefined && !this.live) this.find();
    if (this.follow && !this.heated && (t > 20 || v.duration - t < 60)) { this.heated = true; warm(this.follow, true); }
  }
  draw(t) {
    const d = this.v.duration;
    // Without a length the video has not come (yet): nothing to show, and no broadcast either.
    if (!this.live && !(d > 0)) { this.now.textContent = this.len.textContent = ''; this.done.style.width = 0; return; }
    if (this.live || !isFinite(d)) { this.now.textContent = T('مباشر', 'LIVE'); this.done.style.width = '100%'; this.len.textContent = ''; return; }
    this.now.textContent = clock(t); this.len.textContent = clock(d || 0); this.done.style.width = (d ? t / d * 100 : 0) + '%';
  }
  async save() {
    const v = this.v;
    if (!this.item || this.small || this.live || !(v.duration > 60) || !isFinite(v.duration) || !(v.currentTime > 0)) return;
    this.saved = v.currentTime;
    await change('progress', { url: this.item.url, title: this.item.title, music: !!this.music, pos: Math.round(v.currentTime * 1000), dur: Math.round(v.duration * 1000) }).catch(() => {});
  }

  toggle() {
    const v = this.v;
    if (this.broken) { this.retries = 0; this.start(this.item, .01); return; } // after a failure: try again
    if (v.ended) v.currentTime = 0;
    v.paused ? v.play().catch(() => {}) : v.pause();
    this.wake();
  }
  /** Holding the key goes faster; the video jumps once the key rests. */
  seek(s) {
    const v = this.v;
    this.wake();
    if (this.live || !(v.duration > 0)) return;
    this.held = this.to != null && Date.now() - this.seekAt < 350 ? this.held + 1 : 0; this.seekAt = Date.now();
    const step = s * (this.held > 20 ? 12 : this.held > 6 ? 6 : this.held > 2 ? 2 : 1);
    this.to = Math.max(.1, Math.min(v.duration - 2, (this.to != null ? this.to : v.currentTime) + step));
    this.draw(this.to);
    clearTimeout(this.seekTimer);
    this.seekTimer = setTimeout(() => { v.currentTime = this.to; this.to = null; }, 400);
  }

  onKey(k) {
    const hidden = this.view.el.classList.contains('idle');
    if (this.after && (!this.early || this.after.contains(document.activeElement))) { if (!this.early) this.wake(); return false; }
    if (k === 415 || k === 19) { (k === 19) !== this.v.paused && this.toggle(); return true; }
    if (k === 413) { back(); return true; }
    if (k === 417 || k === 412) { this.seek(k === 417 ? 10 : -10); return true; }
    if (![13, 32, 37, 38, 39, 40].includes(k)) return false;
    this.wake();
    if (k === 32) { this.toggle(); return true; }
    const line = document.activeElement === this.line;
    if (hidden || !this.view.el.contains(document.activeElement)) { this.line.focus(); if (k === 37 || k === 39) this.seek(k === 39 ? 10 : -10); else if (k === 13) this.toggle(); return true; }
    if (line && (k === 37 || k === 39)) { this.seek(k === 39 ? 10 : -10); return true; }
    return false;
  }
  onBack() {
    if (this.after) { this.declined = true; this.drop(); return true; }
    if (!this.view.el.classList.contains('idle') && !this.v.paused && this.line !== document.activeElement) { this.line.focus(); this.view.el.classList.add('idle'); return true; }
    return false;
  }

  async find() {
    const i = this.place(), me = this.run, then = i >= 0 ? this.queue[i + 1] : null, ep = this.queue && this.queue[i] && this.queue[i].ep;
    // The list of a series may not have the very next episode yet: that one is looked for first.
    if (then && !(ep && then.ep > ep + 1)) { if (ep) this.remember(then); return this.follow = then; }
    // Goes on in the mix that is already there, and asks for another one near its end.
    const left = this.ahead.filter(v => !played.has(v.url));
    if (left.length > 1 && !this.episode) return this.follow = left[0];
    this.follow = null;
    try {
      const r = await api('next', null, { item: this.item, skip: [...played].slice(-100) });
      if (me !== this.run) return null;
      if (then && r.ep !== ep + 1) { this.remember(then); return this.follow = then; }
      this.ahead = r.items; this.follow = r.items[0] || null; this.missing = r.missing || 0;
      if (r.ep) this.remember(this.follow);
      if (r.items.length && !this.queue && !this.strip.contains(document.activeElement)) this.buttons(r.items, this.episode);
    } catch (e) { if (me === this.run && then) this.follow = then; }
    return this.follow;
  }
  /** Kept with the history: Home offers this episode once the one playing is over. */
  remember(next) { change('follows', { url: this.item.url, item: next }).catch(() => {}); }
  async step(d) {
    if (d < 0) { const i = this.place(); if (i > 0) this.start(this.queue[i - 1]); return; }
    const me = this.run;
    if (!this.follow) { this.view.el.classList.add('loading'); await this.find(); }
    if (me !== this.run) return;
    this.view.el.classList.remove('loading');
    if (this.follow) this.start(this.follow); else toast(T('لا يوجد فيديو تالٍ', 'There is no next video'));
  }
  drop() { clearInterval(this.count); const had = this.after.contains(document.activeElement); this.after.remove(); this.after = null; this.early = false; if (had) this.line.focus(); }
  /** As on YouTube: the next episode is offered in a corner before this one ends, and then starts without a wait. */
  soon(left) {
    if (this.live || !(this.v.duration > LONG)) return;
    // Gone back in the video: offered again near the end.
    if (left > SOON + 1) { this.declined = false; if (this.after && this.early) this.drop(); return; }
    if (this.after) { if (this.early) this.after.say(left); return; }
    if (left > SOON || left < 1 || this.declined || !this.follow || !lib.settings.autoplay || top_() !== this.view) return;
    this.early = true; this.offer(left);
    // Whoever is using the buttons keeps them.
    if (this.view.el.classList.contains('idle')) this.after.querySelector('.btn').focus();
  }
  offer(left) {
    const n = this.follow, secs = h('div', 'sub'); warm(n, true);
    if (this.missing) toast(T('لم أجد الحلقة ' + this.missing + '. التالي فيديو مشابه.', 'Episode ' + this.missing + ' was not found. A similar video is next.'));
    this.after = h('div', 'after' + (this.early ? ' early' : ''), picture(n.thumb), secs, h('div', 'name', n.title),
      h('div', 'r row', key('btn main', () => this.start(n), T('شغّل الآن', 'Play now')), key('btn', () => this.onBack(), T('إلغاء', 'Cancel'))));
    this.after.say = s => { const t = T('التالي بعد ', 'Next in ') + Math.max(1, Math.ceil(s)); if (secs.textContent !== t) secs.textContent = t; };
    this.after.say(left); this.view.el.append(this.after);
  }
  async ended() {
    if (this.small) { unlook(); return; }
    const me = this.run;
    this.save(); this.icons();
    report('انتهى الفيديو');
    if (!lib.settings.autoplay || this.declined) return;
    if (this.after && this.early && top_() === this.view) { this.start(this.follow); return; }
    if (!this.follow) await this.find();
    if (me !== this.run || !this.follow || top_() !== this.view) return;
    // Music runs on by itself, as on YouTube; anything longer leaves a moment to stop it.
    if (this.v.duration <= LONG && !this.missing) { this.start(this.follow); return; }
    let left = 5; const n = this.follow;
    this.offer(left); this.after.querySelector('.btn').focus();
    this.count = setInterval(() => { if (--left) this.after.say(left); else { clearInterval(this.count); this.start(n); } }, 1000);
  }

  // ---- Picture quality ----
  /** The heights this video has, highest first. */
  heights() { return this.shaka ? [...new Set(this.shaka.getVariantTracks().map(t => t.height).filter(Boolean))].sort((a, b) => b - a) : []; }
  /** Once the video runs well: a better picture from the next part on. What is already loaded plays to its end, so nothing stops. */
  raise(t) {
    if (this.from === null) this.from = t;
    const v = this.v, b = v.buffered, ahead = b.length ? b.end(b.length - 1) - t : 0;
    if (t < this.from) this.from = t;
    if (t - this.from < SETTLED || (ahead < 8 && !(v.duration - t - ahead < 1))) return;
    this.limit(false);
  }
  lower() {
    const now = this.shaka && this.shaka.getVariantTracks().find(x => x.active), below = now && this.heights().find(x => x < now.height);
    if (!below) return;
    this.ceiling = below; report('الشبكة أبطأ من ' + now.height + 'p · ' + below + 'p');
    this.shaka.configure({ abr: { enabled: true, restrictions: { maxHeight: below } } });
  }
  /** Goes up to the height the viewer chose, or the nearest below it. [now]: at once, dropping what is loaded. */
  limit(now) {
    const s = this.shaka, want = lib.settings.quality, all = s ? s.getVariantTracks().filter(t => t.height) : [];
    if (!all.length) return;
    this.raised = true;
    // By itself it rises up to the chosen height only when the network carries it; chosen during the video, it is kept to.
    const fixed = !!want && now;
    s.configure({ abr: { enabled: !fixed, restrictions: { maxHeight: fixed ? Infinity : Math.min(this.ceiling, want || Infinity) } }, streaming: { bufferingGoal: 30 } });
    if (fixed) {
      const h = this.heights(), to = h.find(x => x <= want) || h[h.length - 1], best = all.filter(t => t.height === to).sort((a, b) => b.bandwidth - a.bandwidth)[0];
      if (!best.active) s.selectVariantTrack(best, true, 1);
    }
    this.label();
  }
  label() { this.hd.replaceChildren(icon('settings'), ...(this.v.videoHeight ? [h('span', '', this.v.videoHeight + 'p')] : [])); }
  quality() {
    const all = this.heights(), want = lib.settings.quality, now = want && (all.find(x => x <= want) || all[all.length - 1]);
    if (!all.length) { toast(T('لهذا الفيديو جودة واحدة فقط', 'This video has only one quality')); return; }
    choose(T('جودة الفيديو', 'Video quality'), [0, ...all].map(q => ({ name: q ? qualityName(q) : T('تلقائي (الأنسب للشبكة)', 'Auto (fits the network)'), on: q === now, act: () => change('settings', { quality: q }).then(() => { this.ceiling = Infinity; this.limit(true); }) })));
  }

  // ---- Captions ----
  async captions() {
    const me = this.run; let list = [];
    try { list = (await api('captions', { url: this.item.url })).items; } catch (e) { /* told below */ }
    if (me !== this.run || top_() !== this.view) return;
    if (!list.length) { toast(T('لا توجد ترجمة لهذا الفيديو', 'This video has no captions')); return; }
    const now = this.shown;
    // The viewer's choice stays for the next videos too.
    const pick = c => { if (own(this.item)) try { localStorage.setItem('filmwords', c ? '' : 'off'); } catch (e) { /* no storage */ } change('settings', { captions: c ? c.lang : '' }); this.say(c, true); };
    choose(T('الترجمة', 'Captions'), [{ name: T('إيقاف', 'Off'), on: !now, act: () => pick(null) },
      ...list.map(c => ({ name: c.name, on: now && now.i === c.i && now.to === c.to, act: () => pick(c) }))]);
  }
  /** Shows captions in the language chosen before, when this video has them. */
  async caption() {
    // Arabic subtitles lying beside a film are there to be seen, unless the viewer turned them off.
    let off = false; try { off = localStorage.getItem('filmwords') === 'off'; } catch (e) { /* no storage */ }
    const beside = own(this.item) && !lib.settings.captions && !off;
    const want = lib.settings.captions || (beside ? 'ar' : ''), me = this.run;
    this.shown = null;
    if (!want || this.live) return;
    try {
      const list = (await api('captions', { url: this.item.url })).items, c = list.find(x => x.lang.split('-')[0] === want.split('-')[0] && !(beside && x.to));
      if (me === this.run && c) this.say(c, false);
    } catch (e) { report('الترجمة: ' + e.message); }
  }
  async say(c, asked) {
    const me = this.run;
    clearInterval(this.talk); this.cues = []; this.words.textContent = ''; this.shown = c;
    if (!c) return;
    if (asked && c.to) toast(T('لحظات، نترجم الكلام…', 'One moment, translating…'));
    try {
      const r = await api('caption', { url: this.item.url, i: c.i, to: c.to });
      if (me !== this.run || this.shown !== c) return;
      this.cues = r.cues; this.words.dir = /^(ar|fa|ur|he)/.test(c.lang) ? 'rtl' : 'ltr';
      let last = '';
      this.talk = setInterval(() => {
        const t = this.v.currentTime; let a = 0, b = this.cues.length;
        while (a < b) { const m = (a + b) >> 1; if (this.cues[m][0] <= t) a = m + 1; else b = m; }
        const cue = this.cues[a - 1], text = cue && cue[1] > t ? cue[2] : '';
        if (text !== last) { last = text; this.words.replaceChildren(...(text ? [h('span', '', text)] : [])); }
      }, 120);
    } catch (e) {
      if (me !== this.run) return;
      this.shown = null; report('الترجمة لم تصل · ' + c.lang + ' ' + c.to + ' · ' + e.message);
      if (asked) toast(T('لم تصل هذه الترجمة. جرّب لغة أخرى.', 'These captions did not arrive. Try another language.') + ' (' + e.message.slice(0, 60) + ')');
    }
  }
}
