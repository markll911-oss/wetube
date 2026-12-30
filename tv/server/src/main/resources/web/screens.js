'use strict';
// The screens: home, search, live, subscriptions, my lists and settings as tabs; series, channel and list above them.
const RAIL = [['search', 'البحث', 'Search'], ['mic', 'بحث بالصوت', 'Voice search'], ['home', 'الرئيسية', 'Home'], ['live', 'مباشر', 'Live'], ['subs', 'الاشتراكات', 'Subscriptions'], ['lists', 'قوائمي', 'My lists'], ['movies', 'أفلامي', 'My movies'], ['mine', 'فيديوهاتي', 'My videos'], ['phone', 'ريموت الهاتف', 'Phone remote'], ['settings', 'الإعدادات', 'Settings']];
/** Opens the search listening to the remote's microphone. */
const VOICE = {};
const BUILD = { home, search, live, subs, lists, movies, mine, settings };

/** The logo with the version, in the corner away from the rail. */
const brand = () => h('div', 'brand corner', Object.assign(h('img'), { src: '/logo.png', alt: '' }), h('div', '', Object.assign(h('div', 'name', 'We', h('b', '', 'Tube')), { dir: 'ltr' }), h('div', 'ver', T('النسخة ', 'Version ') + VERSION)));
function tab(name, arg) {
  const act = { mic: () => name === 'search' ? view.talk() : openTab('search', VOICE), phone: phoneRemote };
  const rail = h('nav', 'rail', ...RAIL.map(([id, ar, en]) => key('tab ' + id + (id === name ? ' on' : ''), act[id] || (() => { if (id !== name) openTab(id); else enter(view); }), icon(id), h('span', '', T(ar, en)))));
  const body = h('div'), page = h('div', 'page', brand(), body), el = h('section', 'view tabbed', page, rail);
  if (name !== 'home' && name !== 'search') { const t = RAIL.find(x => x[0] === name); page.firstChild.after(h('div', 'mast', h('h1', '', T(t[1], t[2])))); }
  const view = { el, name, rail, start: () => body.querySelector('.going .f') || body.querySelector('.f') || el.querySelector('.tab.on') };
  view.again = () => { el.querySelectorAll('.card').forEach(c => c.mark && c.mark()); if (view.redo) view.redo(); };
  view.fill = () => BUILD[name](body, view, arg);
  return view;
}
// ---- What each version brought ----
/** The computer puts its version in the names of the page's files. */
const VERSION = +(document.querySelector('script[src*="screens.js"]').src.match(/v=(\d+)/) || [])[1] || 0;
const NEWS = [
  [32, [['«أفلامي»: صورة لكل فيلم واسم مرتب', 'My movies: a poster and a tidy name for each film'], ['ملفات الترجمة SRT بجانب الفيلم تظهر وحدها، والعربية أولًا', 'Subtitle files (SRT) beside a film show by themselves, Arabic first']]],
  [31, [['الدخول بحساب يوتيوب من صفحة WeTube على الكمبيوتر، يُستخدم فقط عندما يرفض يوتيوب التشغيل بدون حساب', 'Sign in to YouTube on the WeTube page on the computer; used only when YouTube refuses to play without an account']]],
  [30, [['قسم «أفلامي»: أفلام الهارد الخارجي الموصول بالكمبيوتر، بمجلداتها', 'My movies: the films on an external disk connected to the computer, in their folders']]],
  [29, [['WeTube يسأل يوتيوب أقل بكثير، حتى لا يوقف المشاهدة من شبكة البيت', 'WeTube asks YouTube far less, so it is less likely to pause watching from your home']]],
  [28, [['قسم «فيديوهاتي»: شغّل ملفات الفيديو الموجودة على كمبيوترك', 'My videos: play the video files on your computer']]],
  [27, [['التنقل أخف في الوضع العادي، والمعاينة باقية مع الصوت', 'Moving is lighter in normal mode; videos still play inside the frame with sound']]],
  [26, [['المعاينة داخل الإطار صارت مع الصوت', 'Videos inside the frame now play with sound'], ['صور أخف يجهزها الكمبيوتر، فيخف التنقل', 'Lighter pictures, made ready by the computer'], ['الوضع الخفيف في الإعدادات إذا كان التلفاز بطيئًا', 'Light mode in Settings, for a slow TV'], ['WeTube يفتح مع وندوز، والكمبيوتر لا ينام أثناء المشاهدة', 'WeTube opens with Windows, and the computer stays awake while you watch']]],
  [25, [['قف على الفيديو فيشتغل داخل الإطار، واضغط OK فيكبر ويكمل', 'Rest on a video and it plays inside the frame; press OK and it grows and goes on'], ['صوت المعاينة وإيقافها من الإعدادات', 'Sound for it, or off, in Settings']]],
  [24, [['الحلقات من قناة المسلسل نفسه، بلا خلط مع مسلسلات اسمها قريب', 'Episodes come from the series’ own channel, not mixed with series of a similar name']]],
  [23, [['احفظ أي مسلسل في مجلد: يجمع حلقاته، ويضيف الجديدة وحده', 'Save any series in a folder: it gathers the episodes and adds new ones by itself'], ['مجلداتك تظهر أولًا في الرئيسية و«مسلسلات باكستانية»', 'Your folders come first on Home and in Pakistani dramas']]],
  [22, [['الأغاني تبدأ دائمًا من أولها، والمسلسلات والأفلام تكمل من مكانها', 'Songs always start from the beginning; series and films go on where you stopped']]],
  [21, [['الإطار الأبيض والتوهّج يظهران الآن على التلفاز', 'The white frame and its glow now show on the TV']]],
  [20, [['إطار جديد: الفيديو يكبر مع توهّج أبيض وأنت تتحرك', 'New frame: the video grows with a white glow as you move'], ['الترجمة العربية تصل حتى إذا رفض يوتيوب ترجمتها', 'Arabic captions arrive even when YouTube refuses to translate them'], ['نافذة الحلقة التالية تظهر قبل النهاية بـ 15 ثانية، ثم تبدأ وحدها', 'The next episode is offered 15 seconds before the end, then starts by itself']]],
  [19, [['البحث بالصوت بضغطة واحدة: الكمبيوتر يضغط مايك لوحة التلفاز عنك', 'Voice search with one press: the computer presses the TV keyboard’s microphone for you']]],
  [18, [['البحث بالصوت: كلامك ينكتب في شريط البحث فوق، ثم يبدأ البحث وحده', 'Voice search: what you say appears in the search bar on top, then the search starts by itself'], ['بحث بالصوت من الهاتف في صفحة الريموت', 'Voice search from the phone on the remote page'], ['إصلاح البث المباشر الذي كان يقف بخطأ 400', 'A fix for live broadcasts that stopped with error 400']]],
  [16, [['«تابع المشاهدة» أول الشاشة: آخر حلقة وأين توقفت، أو الحلقة التالية', '“Continue watching” comes first: the last episode and where you stopped, or the next one'], ['الحلقة 8 تعمل بعد 7 وحدها، من نفس الموسم وبدون الإعلانات القصيرة', 'Episode 8 plays after 7 by itself, from the same season and never a trailer']]],
  [15, [['شكل جديد مثل يوتيوب على التلفاز: قائمة جانبية، وفيديوهات أكبر، وخط أوضح', 'A new look like YouTube’s on TVs: a menu at the side, larger videos and clearer text'], ['مشغّل جديد: العنوان في الأعلى، وزر الاشتراك تحت الفيديو', 'A new player: the title on top, and a Subscribe button under the video']]],
  [14, [['التنقل أخف وأسرع', 'Moving around is lighter and faster'], ['نتائج البحث تصل أسرع', 'Search results arrive sooner']]],
  [13, [['الفيديو يبدأ فورًا بوضوح متوسط، ثم يرتفع وحده بدون انقطاع', 'Videos start at once in a medium quality, which then rises without a stop']]],
  [12, [['شاشة بحث مثل يوتيوب: لوحة حروف عربية وإنجليزية داخل البرنامج', 'A search screen like YouTube’s, with its own Arabic and English keyboard'], ['الاقتراحات والنتائج تظهر أثناء الكتابة', 'Suggestions and results appear while you type']]],
  [11, [['رقم النسخة يظهر بجانب الشعار', 'The version number shows next to the logo'], ['قائمة «ما الجديد» بعد كل تحديث، وتجدها في الإعدادات', 'A “What’s new” list after each update, also in Settings']]],
  [10, [['الفيديو يبدأ أسرع', 'Videos start sooner'], ['بحث بالصوت من مايك الريموت', 'Voice search with the remote’s microphone']]],
  [9, [['WeTube صار تطبيقًا على التلفاز، وأسهم الريموت تعمل فيه', 'WeTube is an app on the TV, where the remote’s arrows work']]],
  [8, [['ترجمة الفيديو واختيار الجودة', 'Captions and a choice of video quality'], ['قائمة عمليات البحث السابقة', 'A list of recent searches'], ['الأغنية التالية تعمل وحدها', 'The next song plays by itself']]],
];
/** [since]: only what came after that version. */
function whatsNew(since) {
  const box = h('div', 'box wide news'), done = key('btn main', () => back(), T('تم', 'Done'));
  box.append(h('h2', '', T('ما الجديد', 'What’s new')), ...NEWS.filter(n => n[0] > since).map(([n, all]) => h('section', '', h('h3', '', T('النسخة ', 'Version ') + n), h('ul', '', ...all.map(a => h('li', '', T(a[0], a[1])))))), h('div', 'r', done));
  show({ el: h('section', 'view sheet', box), over: true, start: () => done });
}
/** Once after each update. */
function tellNews() {
  let last = VERSION;
  try { last = +localStorage.getItem('version') || VERSION - 1; localStorage.setItem('version', VERSION); } catch (e) { /* no storage */ }
  if (last < VERSION && stack.length === 1) whatsNew(last);
}
const scripts = {};
const script = src => scripts[src] = scripts[src] || new Promise((ok, no) => { const s = h('script'); s.src = src; s.onload = ok; s.onerror = () => { delete scripts[src]; no(new Error(src)); }; document.head.append(s); });
/** The address a phone opens to be the remote, also as a code for its camera. */
async function phoneRemote() {
  const box = h('div', 'box wide', h('h2', '', T('الهاتف كريموت', 'Your phone as the remote'))), el = h('section', 'view sheet', box);
  show({ el, over: true });
  let s = null;
  try { s = await api('state'); await script('/qrcode.js'); } catch (e) { /* told below */ }
  if (!s || !s.addresses[0]) { box.append(h('p', 'note bad', T('تعذّر معرفة عنوان الكمبيوتر.', 'The computer’s address is not known.'))); return; }
  // The TV reached the computer at this address, so a phone at home does too.
  const host = /^(localhost|127\.)/.test(location.hostname) ? s.addresses[0] : location.host, code = h('div', 'qr');
  if (window.qrcode) { const q = qrcode(0, 'M'); q.addData('http://' + host + '/remote'); q.make(); code.innerHTML = q.createSvgTag({ cellSize: 8, margin: 16, scalable: true }); }
  const done = key('btn main', () => back(), T('تم', 'Done')), url = h('p', 'url', host + '/remote'); url.dir = 'ltr';
  box.append(h('div', 'pair', code, h('div', '', h('p', '', T('وجّه كاميرا الهاتف إلى الرمز، ثم افتح الرابط.', 'Point the phone’s camera at the code, then open the link.')), h('p', '', T('أو اكتب في متصفح الهاتف:', 'Or type in the phone’s browser:')), url,
    h('p', 'note', T('يجب أن يكون الهاتف على شبكة المنزل نفسها.', 'The phone must be on the same home network.')), h('div', 'r', done))));
  go(done);
}

/** Home stays at the bottom, so Back from any other tab leads there. */
function openTab(name, arg) {
  const put = () => {
    if (name === 'home' && !arg) return;
    const v = tab(name, arg); show(v); v.fill();
    if (!arg) enter(v);
  };
  if (stack.length > 1) { afterBack = put; history.go(1 - stack.length); } else put();
}

const section = (host, title) => { const s = h('section', '', h('h2', '', title)); host.append(s); return s; };
/** A row of videos that takes no room when it stays empty. */
async function later(host, title, load, make) {
  const s = section(host, title), row = strip(waiting(4)); s.append(row);
  try { const items = await load(); if (!items.length) s.remove(); else row.replaceChildren(...items.map(make || (v => card(v)))); } catch (e) { s.remove(); }
}

// ---- Home ----
const TOPICS = [['الكل', 'All', '', ''], ['مسلسلات', 'Series', 'مسلسل مترجم الحلقة', 'drama episode'], ['مسلسلات باكستانية', 'Pakistani dramas', 'مسلسل باكستاني مترجم الحلقة', 'مسلسل باكستاني مترجم الحلقة'], ['أغاني', 'Music', 'اغاني', 'music'], ['أفلام', 'Movies', 'فيلم كامل', 'full movie']];
/** Where a video was left. */
function where(v) {
  const s = seen.get(v.url);
  return s && s.pos > 0 ? T('توقفت عند ', 'Stopped at ') + clock(s.pos / 1000) : v.after ? T('الحلقة التالية', 'Next episode') : T('من البداية', 'From the beginning');
}
/** A saved series: its folder, with how many episodes came since it was last opened. */
function folder(s, redraw) {
  const pic = picture(s.thumb);
  if (s.fresh) pic.append(h('span', 'badge new', s.fresh === 1 ? T('حلقة جديدة', 'New episode') : T(s.fresh + ' حلقات جديدة', s.fresh + ' new')));
  pic.append(h('span', 'badge', s.count + T(' حلقة', ' episodes')));
  const b = key('card folder', () => openSeries(s.seed, s.name), pic, h('span', 'name', s.name), h('span', 'sub', [s.last ? T('آخر حلقة: ', 'Last: episode ') + s.last : '', ago(s.at)].filter(Boolean).join(' · ')));
  b.menu = () => choose(s.name, [{ name: T('فتح', 'Open'), act: b.onclick }, { name: T('إزالة من مسلسلاتي', 'Remove from My series'), act: () => change('showDrop', { id: s.id }).then(redraw) }]);
  return b;
}
const saveShow = (seed, name) => change('showSave', { item: seed, name: name || '' }).then(() => toast(T('حُفظ المسلسل. تجده أولًا في «مسلسلات باكستانية» والرئيسية.', 'Series saved. Find it first in Pakistani dramas and on Home.')));
/** The line in a video's or series' menu, when it is not saved yet. */
const saving = (seed, name) => lib.shows.some(s => s.seed.url === seed.url || s.name === name) ? [] : [{ name: T('احفظ المسلسل في مجلد', 'Save the series in a folder'), act: () => saveShow(seed, name) }];
function home(body, view) {
  const page = h('div'), chips = h('div', 'r chips', ...TOPICS.map((t, i) => key('chip', () => pick(i), T(t[0], t[1]))));
  body.append(chips, page);
  let at = -1, mine = null;
  // Rows made from this viewer's own history and lists, drawn again on coming back from a video.
  const own = () => {
    if (!mine) return;
    mine.replaceChildren();
    if (at === 0 && lib.going.length) {
      const s = section(mine, T('تابع المشاهدة', 'Continue watching')); s.classList.add('going');
      s.append(strip(lib.going.map(v => card(v, null, [{ name: T('إزالة من «تابع المشاهدة»', 'Remove from Continue watching'), act: () => change('leave', { item: v }).then(() => { own(); enter(view); }) }], where(v)))));
    }
    if (lib.shows.length) section(mine, T('مسلسلاتي', 'My series')).append(strip(lib.shows.map(s => folder(s, () => { own(); enter(view); }))));
    if (at === 0 && lib.playlists.length) section(mine, T('قوائمي', 'My lists')).append(strip(lib.playlists.map(listCard)));
  };
  function pick(i) {
    if (i === at) return;
    at = i; [...chips.children].forEach((c, n) => c.classList.toggle('on', n === i));
    page.replaceChildren(); mine = null;
    // The saved series come before everything else in both pages of series.
    if (i === 1 || i === 2) { page.append(mine = h('div')); own(); }
    if (i) { results(page, T(TOPICS[i][2], TOPICS[i][3]), {}); return; }
    const foryou = h('div'); page.append(mine = h('div'), foryou); own();
    // The mix can need a moment the first time, so the page does not wait for it.
    api('foryou').then(r => {
      const items = r.items.filter(v => !seen.has(v.url));
      if (!items.length || !foryou.isConnected) return;
      section(foryou, T('مقترح لك', 'For you')).append(strip(items.map(v => card(v))));
    }).catch(() => {});
    if (lib.subs.length) { const f = h('div'); page.append(f); later(f, T('جديد من اشتراكاتك', 'New from your subscriptions'), async () => (await api('feed')).items.slice(0, 30)); }
    grid(section(page, T('رائج الآن', 'Trending')), () => api('home'), T('لا يوجد شيء الآن. جرّب البحث أو أحد الأقسام في الأعلى.', 'Nothing right now. Try the search or a topic above.'));
  }
  view.redo = own;
  // An episode found while the TV shows this page.
  let asked = Date.now();
  setInterval(async () => {
    // Often while a folder is still being filled, seldom otherwise.
    if (!lib.shows.length || top_() !== view || Date.now() - asked < (lib.shows.some(s => !s.whole) ? 0 : 3e5)) return;
    asked = Date.now();
    const had = JSON.stringify(lib.shows);
    try { const l = await api('library'); if (JSON.stringify(l.shows) === had) return; keep(l); } catch (e) { return; }
    if (!mine) return;
    // The viewer may stand on one of the folders.
    const on = mine.contains(document.activeElement) ? [...mine.querySelectorAll('.f')].indexOf(document.activeElement) : -1;
    own(); if (on >= 0) { const f = mine.querySelectorAll('.f'); go(f[Math.min(on, f.length - 1)]); }
  }, 4000);
  pick(0);
}

// ---- Search ----
function seriesCard(s) {
  const pic = picture(s.thumb); if (s.count) pic.append(h('span', 'badge', s.count + T(s.url ? ' فيديو' : ' حلقة', s.url ? ' videos' : ' episodes')));
  const b = key('card', () => s.url ? openPlaylist(s) : openSeries(s.seed, s.name), pic, h('span', 'name', s.name), h('span', 'sub', T('كل الحلقات بالترتيب', 'All episodes in order')));
  if (s.seed) b.menu = () => choose(s.name, [{ name: T('فتح', 'Open'), act: b.onclick }, ...saving(s.seed, s.name)]);
  return b;
}
function results(host, q, filter, quiet) {
  const top = h('div'); host.append(top);
  return grid(host, async () => {
    const r = await api('search', { q, ...filter });
    if (r.series.length) { const s = h('section', '', h('h2', '', T('مسلسلات في النتائج', 'Series in the results')), strip(r.series.map(seriesCard))); top.replaceChildren(s, h('h2', '', T('الفيديوهات', 'Videos'))); }
    return r;
  }, T('لا توجد نتائج. جرّب كلمة أخرى أو فترة أطول.', 'No results. Try another word or a longer time.'), false, quiet);
}
const FILTERS = [
  ['sort', 'الترتيب', 'Sort', [['', 'الأنسب', 'Relevance'], ['NEWEST', 'الأحدث أولًا', 'Newest first'], ['OLDEST', 'الأقدم أولًا', 'Oldest first'], ['VIEWS', 'الأكثر مشاهدة', 'Most viewed']]],
  ['date', 'تاريخ الرفع', 'Upload date', [['', 'أي وقت', 'Any time'], ['TODAY', 'اليوم', 'Today'], ['WEEK', 'هذا الأسبوع', 'This week'], ['MONTH', 'آخر شهر', 'Last month'], ['MONTHS3', 'آخر 3 شهور', 'Last 3 months'], ['YEAR', 'آخر سنة', 'Last year']]],
  ['length', 'المدة', 'Length', [['', 'أي طول', 'Any length'], ['SHORT', 'أقل من 4 دقائق', 'Under 4 minutes'], ['MEDIUM', '4 إلى 20 دقيقة', '4–20 minutes'], ['LONG', 'أكثر من 20 دقيقة', 'Over 20 minutes']]],
];
// ---- Live ----
async function live(body, view, force) {
  const page = h('div');
  body.append(h('div', 'r chips', key('btn', () => { page.replaceChildren(); fill(true); }, T('تحديث', 'Refresh'))), page);
  async function fill(force) {
    let names;
    try { names = (await api('live')).sections; } catch (e) { page.append(h('p', 'note bad', T('لم تصل القنوات. السبب: ', 'The channels did not arrive. Reason: ') + e.message)); return; }
    const rows = names.map(n => { const s = section(page, n), row = strip(waiting(4)); s.append(row); return row; });
    // One section after another: asking for every channel at once makes YouTube refuse.
    for (let i = 0; i < rows.length && page.contains(rows[i]) && view.el.isConnected; i++) {
      let items = [];
      try { items = (await api('live', { i, force: force ? 1 : 0 })).items; } catch (e) { /* shown as empty */ }
      if (items.length) rows[i].replaceChildren(...items.map(v => card(v)));
      else rows[i].replaceWith(h('p', 'note', T('لا يوجد شيء هنا الآن. جرّب «تحديث».', 'Nothing here right now. Try Refresh.')));
    }
  }
  fill(false);
}

// ---- Subscriptions ----
const face = url => { const i = h('img', 'face'); i.alt = ''; i.onerror = () => { i.onerror = null; i.src = '/logo.png'; }; i.src = url || '/logo.png'; return i; };
function subs(body, view) {
  const draw = () => {
    body.replaceChildren();
    if (!lib.subs.length) { body.append(h('h2', '', T('لا توجد اشتراكات بعد', 'No subscriptions yet')), h('p', 'note', T('افتح أي قناة واضغط «اشتراك»، فتظهر هنا مع أحدث فيديوهاتها.', 'Open any channel and press Subscribe; it appears here with its latest videos.')), h('div', 'r chips', key('btn', () => openTab('search'), T('ابحث عن قناة', 'Search for a channel')))); return; }
    body.append(strip(lib.subs.map(c => key('person', () => openChannel(c.url, c.name), face(c.avatar), h('span', '', c.name)))));
    grid(section(body, T('أحدث الفيديوهات', 'Latest videos')), () => api('feed'), T('لم يصل شيء من القنوات الآن.', 'Nothing arrived from the channels right now.'));
  };
  let shown = null;
  view.redo = () => { const now = lib.subs.map(c => c.url).join(); if (now !== shown) { shown = now; draw(); } };
  view.redo();
}

// ---- My lists ----
function listCard(p) {
  const pic = picture((p.items[0] || {}).thumb); pic.append(h('span', 'badge', p.items.length + T(' فيديو', ' videos')));
  return key('card', () => openList(p.id), pic, h('span', 'name', p.name));
}
function lists(body, view) {
  view.redo = () => {
    body.replaceChildren(h('div', 'r chips', key('btn main', () => newList(undefined, view.redo), T('+ قائمة جديدة', '+ New list'))));
    if (lib.playlists.length) body.append(strip(lib.playlists.map(listCard)));
    else body.append(h('p', 'note', T('لإضافة فيديو إلى قائمة: قف عليه واضغط OK مطولًا، ثم «أضف إلى قائمة».', 'To add a video to a list: stand on it, hold OK, then choose “Add to a list”.')));
    if (lib.history.length) section(body, T('شاهدتَ مؤخرًا', 'Recently watched')).append(strip(lib.history.slice(0, 40).map(v => card(v))));
  };
  view.redo();
}
function openList(id) {
  const el = h('section', 'view'), view = { el };
  view.again = () => {
    const p = lib.playlists.find(x => x.id === id);
    el.replaceChildren(); if (!p) return;
    const del = key('btn', () => choose(T('حذف «' + p.name + '»؟', 'Delete “' + p.name + '”?'), [{ name: T('لا', 'No'), act: () => {} }, { name: T('نعم، احذف القائمة', 'Yes, delete the list'), act: () => change('deleteList', { id }).then(() => back()) }]), T('حذف القائمة', 'Delete list'));
    el.append(h('div', 'r head', h('h1', '', p.name), p.items.length ? key('btn main', () => play(p.items[0], p.items), T('تشغيل الكل', 'Play all')) : null, del));
    if (!p.items.length) el.append(h('p', 'note', T('القائمة فارغة.', 'The list is empty.')));
    el.append(...rows(p.items.map(v => card(v, p.items, [{ name: T('إزالة من القائمة', 'Remove from the list'), act: () => change('remove', { id, url: v.url }).then(() => { view.again(); enter(view); }) }]))));
  };
  view.again(); show(view);
}

// ---- My videos: files on the computer ----
function mine(body) {
  const page = h('div');
  body.append(h('div', 'r chips', key('btn', () => fill(), T('تحديث', 'Refresh'))), page);
  async function fill() {
    let r;
    try { r = await api('mine'); } catch (e) { page.replaceChildren(h('p', 'note bad', T('لم تصل الملفات. السبب: ', 'The files did not arrive. Reason: ') + e.message)); return; }
    const path = h('bdi', '', r.folder); path.dir = 'ltr';
    page.replaceChildren(h('p', 'note', r.groups.length ? T('المجلد: ', 'Folder: ') : T('لا توجد فيديوهات بعد. انسخ ملفاتك على الكمبيوتر إلى هذا المجلد، ثم اضغط «تحديث»: ', 'No videos yet. On the computer, copy your files to this folder, then press Refresh: '), path));
    for (const g of r.groups) (g.name ? section(page, g.name) : page).append(...rows(g.items.map(v => card(v, g.items))));
  }
  fill();
}

// ---- My movies: an external disk on the computer ----
const gigas = n => '\u2066' + (n >= 1e9 ? (n / 1e9).toFixed(1) + ' GB' : Math.max(1, Math.round(n / 1e6)) + ' MB') + '\u2069';
function movieFolder(d) {
  const pic = picture(''); pic.append(icon('mine'), h('span', 'badge', d.count + T(' فيديو', ' videos')));
  return key('card folder', () => {
    const page = h('div'), view = { el: h('section', 'view', h('div', 'r head', h('h1', '', d.name)), page) };
    show(view); movieList(page, d.folder, view);
  }, pic, h('span', 'name', d.name));
}
/** Drawn a part at a time: a disk can hold more than a TV can carry. */
async function movieList(page, dir, view, again) {
  let r;
  for (;;) {
    try { r = await api('movies', { dir, again: again ? 1 : 0 }); } catch (e) { page.replaceChildren(h('p', 'note bad', T('لم تصل الأفلام. السبب: ', 'The films did not arrive. Reason: ') + e.message)); return; }
    if (!r.busy) break;
    again = false;
    page.replaceChildren(h('p', 'note', T('جارٍ قراءة الهارد… قد يأخذ ذلك دقيقة في أول مرة.', 'Reading the disk… this can take a minute the first time.')));
    await new Promise(ok => setTimeout(ok, 1000));
    if (!page.isConnected) return;
  }
  if (!r.items.length) {
    page.replaceChildren(h('p', 'note', (r.roots || []).length ? T('لا توجد ملفات فيديو على الهارد.', 'There are no video files on the disk.') : T('لم أجد هاردًا خارجيًا. تأكد أنه موصول بالكمبيوتر ثم اضغط «تحديث»، أو اختر مجلد الأفلام من صفحة WeTube على الكمبيوتر.', 'No external disk found. Check that it is connected to the computer and press Refresh, or choose the folder on WeTube’s page on the computer.')));
    return;
  }
  // Films stand as posters, six beside each other; numbered episodes and folders as everywhere else.
  const folders = r.items.filter(v => v.folder), films = r.items.filter(v => v.url), queue = r.series ? films : null, box = h('div', '', ...rows(folders.map(movieFolder))), end = h('div', 'note'); let at = 0;
  const more = () => { const part = films.slice(at, at += 30); box.append(...rows(part.map(v => card(v, queue, null, gigas(v.size))), r.series ? 3 : 6)); if (at >= films.length) { watch.disconnect(); end.remove(); } };
  const watch = new IntersectionObserver(e => { if (e.some(x => x.isIntersecting)) more(); }, { root: null, rootMargin: '100% 0px' });
  page.replaceChildren(box, end); more(); if (end.isConnected) watch.observe(end);
  if (view && top_() === view && !view.el.contains(document.activeElement)) enter(view);
}
function movies(body) {
  const page = h('div');
  body.append(h('div', 'r chips', key('btn', () => movieList(page, '', null, true), T('تحديث', 'Refresh'))), page);
  movieList(page, '');
}

// ---- Settings ----
function settings(body, view) {
  const set = async o => { await change('settings', o); body.replaceChildren(); settings(body, view); };
  const s = lib.settings, line = (name, ...kids) => body.append(h('div', 'r set', h('span', '', name), ...kids));
  const pick = (on, name, act) => key('chip' + (on ? ' on' : ''), act, name);
  const lang = to => change('settings', { english: to }).then(reopen);
  line(T('اللغة', 'Language'), pick(!s.english, 'العربية', () => lang(false)), pick(s.english, 'English', () => lang(true)));
  line(T('اللون', 'Colour'), ...COLOURS.map((c, i) => { const b = key('dot' + (i === s.accent ? ' on' : ''), async () => { await set({ accent: i }); go(body.querySelectorAll('.dot')[i]); }); b.style.background = c[2]; b.setAttribute('aria-label', T(c[0], c[1])); return b; }));
  const auto = v => async () => { await set({ autoplay: v }); go(body.querySelectorAll('.set')[2].querySelector('.on')); };
  line(T('تشغيل التالي تلقائيًا', 'Play the next one by itself'), pick(s.autoplay, T('نعم', 'Yes'), auto(true)), pick(!s.autoplay, T('لا', 'No'), auto(false)));
  const again = (o, n) => async () => { await set(o); go(body.querySelectorAll('.set')[n].querySelector('.on')); };
  line(T('جودة الفيديو', 'Video quality'), ...QUALITIES.map(q => pick(s.quality === q, qualityName(q), again({ quality: q }, 3))));
  line(T('الترجمة', 'Captions'), ...[['', T('إيقاف', 'Off')], ['ar', 'العربية'], ['en', 'English']].map(([l, n]) => pick(s.captions === l, n, again({ captions: l }, 4))));
  line(T('المعاينة داخل الإطار', 'Play inside the frame'), ...s.light ? [h('span', 'sub', T('متوقفة في الوضع الخفيف', 'Off in light mode'))] : [['', T('مع الصوت', 'With sound')], ['mute', T('بلا صوت', 'Silent')], ['off', T('إيقاف', 'Off')]].map(([l, n]) => pick((s.preview || '').replace('sound', '') === l, n, again({ preview: l }, 5))));
  line(T('الوضع الخفيف', 'Light mode'), pick(!!s.light, T('نعم', 'On'), again({ light: true }, 6)), pick(!s.light, T('لا', 'Off'), again({ light: false }, 6)));
  line(T('الريموت', 'Remote'), key('btn', phoneRemote, T('استخدم الهاتف كريموت', 'Use your phone as the remote')));
  line(T('سجل المشاهدة', 'Watch history'), key('btn', () => choose(T('مسح السجل ومواضع المتابعة؟', 'Clear the history and watched positions?'), [{ name: T('لا', 'No'), act: () => {} }, { name: T('نعم، امسح', 'Yes, clear'), act: () => change('clearHistory', {}).then(() => toast(T('مُسح السجل', 'History cleared'))) }]), T('مسح السجل', 'Clear history')));
  line(T('النسخة ', 'Version ') + VERSION, key('btn', () => whatsNew(0), T('ما الجديد', 'What’s new')));
  body.append(h('p', 'note', T('الاشتراكات والقوائم والسجل محفوظة على الكمبيوتر.', 'Subscriptions, lists and history are kept on the computer.') + ' Chromium ' + engine));
}

// ---- A series ----
function openSeries(seed, name) {
  const el = h('section', 'view'), title = h('h1', '', name || seed.title), note = h('p', 'note'), box = h('div'), playKey = key('btn main', () => {}, T('تشغيل', 'Play'));
  const v = { el, start: () => playKey }; let eps = [], drawn = '', saved = null, turn = 0;
  const fresh = new Set();
  const label = () => { keepKey.textContent = saved ? T('محفوظ ✓', 'Saved ✓') : T('احفظ المسلسل', 'Save series'); };
  const keepKey = key('btn', async () => {
    if (!saved) { await saveShow(seed, title.textContent); saved = 'yes'; label(); look(); return; }
    choose(T('إزالة المسلسل من مسلسلاتي؟', 'Remove the series from My series?'), [{ name: T('لا', 'No'), act: () => {} }, { name: T('نعم، أزله', 'Yes, remove it'), act: () => change('showDrop', { id: saved }).then(() => { saved = null; fresh.clear(); label(); }) }]);
  }, '');
  label();
  el.append(h('div', 'r head', title, playKey, keepKey), note, box);
  // Goes on after the last episode watched to the end, or in the middle of the one left open.
  // The one watched last counts, not the highest number.
  const resume = () => { const last = lib.history.find(v => eps.some(e => e.url === v.url)), i = last ? eps.findIndex(e => e.url === last.url) : 0, s = last && seen.get(last.url); return s && s.part >= .97 ? Math.min(i + 1, eps.length - 1) : i; };
  const draw = () => {
    const at = resume(), here = document.activeElement.v;
    const left = seen.get((eps[at] || {}).url);
    playKey.textContent = left && left.part > .01 && left.part < .97 ? T('تابع الحلقة ' + eps[at].ep + ' من ', 'Continue episode ' + eps[at].ep + ' from ') + clock(left.pos / 1000) : T('تشغيل الحلقة ', 'Play episode ') + (eps[at] || {}).ep; playKey.onclick = () => play(eps[at], eps);
    const now = eps.map(e => e.url + (e.fresh ? '!' : '')).join();
    if (now === drawn) { box.querySelectorAll('.card').forEach(c => c.mark()); return; }
    drawn = now; box.replaceChildren();
    box.append(...rows(eps.map(e => card(e, eps))));
    const same = here && top_() === v && [...box.querySelectorAll('.card')].find(c => c.v.url === here.url);
    if (same) go(same);
  };
  v.again = draw;
  show(v);
  async function look() {
    const me = ++turn;
    while (el.isConnected && me === turn) {
      let r;
      try { r = await api('series', null, seed); } catch (e) { note.textContent = T('توقف البحث عن الحلقات. السبب: ', 'The search for episodes stopped. Reason: ') + e.message; note.className = 'note bad'; return; }
      if (me !== turn) return;
      saved = r.saved || null; label();
      // New until this page is left; the folder itself forgets it now.
      const added = r.items.filter(e => e.fresh && !fresh.has(e.ep)); added.forEach(e => fresh.add(e.ep));
      if (added.length) change('showSeen', { id: saved }).catch(() => {});
      eps = r.items.map(e => ({ ...e, fresh: fresh.has(e.ep) })); title.textContent = name || r.name; draw();
      note.textContent = eps.length + T(' حلقة', ' episodes') + (!r.done ? r.saved ? T(' · جارٍ البحث عن حلقات جديدة…', ' · looking for new episodes…') : T(' · جارٍ البحث عن باقي الحلقات…', ' · looking for the others…') : r.saved ? T(' · الحلقات الجديدة تُضاف وحدها', ' · new episodes are added by themselves') : '');
      if (r.done) return;
      await new Promise(ok => setTimeout(ok, 2000));
    }
  }
  look();
}

// ---- A channel, and one of its playlists ----
function openChannel(url, name) {
  const el = h('section', 'view'), title = h('h1', '', name || ''), info = h('p', 'note'), page = h('div'), pic = face('');
  let c = { url, name: name || '', avatar: '' }, first = null;
  const on = () => lib.subs.some(s => s.url === c.url);
  const sub = key('btn', async () => { await change('subscribe', { channel: c }); paint(); toast(on() ? T('اشتركت في ', 'Subscribed to ') + c.name : T('أُلغي الاشتراك', 'Unsubscribed')); }, '');
  const paint = () => { sub.textContent = on() ? T('مشترك ✓', 'Subscribed ✓') : T('اشتراك', 'Subscribe'); sub.classList.toggle('main', !on()); };
  const kinds = [[T('الفيديوهات', 'Videos'), () => grid(page, () => first, T('لا توجد فيديوهات.', 'No videos.'))],
    [T('المسلسلات', 'Series'), shows], [T('مباشر', 'Live'), () => grid(page, () => api('broadcasts', { url }), T('لا يوجد بث مباشر في هذه القناة.', 'No broadcasts on this channel.'))]];
  const chips = h('div', 'r chips', ...kinds.map((k, i) => key('chip', () => pick(i), k[0])));
  function pick(i) { [...chips.children].forEach((x, n) => x.classList.toggle('on', n === i)); page.replaceChildren(); kinds[i][1](); }
  async function shows() {
    const box = h('div', '', h('div', 'three', ...waiting(ACROSS))); page.append(box);
    try {
      const all = (await api('shows', { url })).shows;
      box.replaceChildren(); if (!all.length) box.append(h('p', 'note', T('لا توجد مسلسلات في هذه القناة.', 'No series on this channel.')));
      box.append(...rows(all.map(seriesCard)));
    } catch (e) { box.replaceChildren(h('p', 'note bad', e.message)); }
  }
  el.append(h('div', 'r head', pic, h('div', '', title, info), sub), chips, page); paint();
  show({ el, again: () => el.querySelectorAll('.card').forEach(x => x.mark && x.mark()) });
  first = api('channel', { url }).then(r => {
    c = r.channel; title.textContent = c.name; pic.src = c.avatar || '/logo.png'; paint();
    info.textContent = [r.handle && '\u2066' + r.handle + '\u2069', r.subscribers > 0 ? count(r.subscribers) + T(' مشترك', ' subscribers') : ''].filter(Boolean).join(' · ');
    return r;
  });
  pick(0);
}
function openPlaylist(p) {
  const el = h('section', 'view'), box = h('div'); let all = [];
  const run = key('btn main', () => { if (all.length) play(all[0], all); }, T('تشغيل الكل', 'Play all'));
  el.append(h('div', 'r head', h('h1', '', p.name), run), box);
  show({ el, again: () => el.querySelectorAll('.card').forEach(x => x.mark && x.mark()) });
  grid(box, async () => { const r = await api('playlist', { url: p.url }); all = r.items; return r; }, T('القائمة فارغة.', 'The list is empty.'), true);
}

// ---- Start, and what the computer or a phone sends ----
let number = null, lost = false, version = '';
async function poll() {
  try {
    const s = await api('state');
    if (lost) { lost = false; toast(T('عاد الاتصال بالكمبيوتر', 'Connected to the computer again')); }
    // A new version was started on the computer, or the language was changed on another device: open the page again, unless something is playing.
    if (((version && version !== s.version) || !!lib.settings.english !== english) && !P) { reopen(); return; }
    if (!version) version = s.version;
    if (number !== null && s.number !== number) { if (s.url) play({ url: s.url, title: '…' }); else openTab('search', s.search); }
    number = s.number;
  } catch (e) { if (!lost) { lost = true; toast(T('انقطع الاتصال بالكمبيوتر. تأكد أن WeTube مفتوح عليه.', 'Lost the computer. Check that WeTube is open on it.')); } }
  setTimeout(poll, 3000);
}
(async () => {
  for (;;) { try { keep(await api('library')); break; } catch (e) { toast('تعذّر الوصول إلى الكمبيوتر. تأكد أن WeTube مفتوح عليه.'); await new Promise(ok => setTimeout(ok, 3000)); } }
  const v = tab('home'); show(v); v.fill(); enter(v); opening.then(() => { tellNews(); poll(); listen(); needShaka(); });
  report('فُتحت الصفحة على التلفاز');
})();
