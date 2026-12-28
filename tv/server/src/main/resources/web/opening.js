'use strict';
// The logo when the pages open, with the viewer's sound. Runs before the other scripts, and holds back what they draw:
// on a TV, pictures and scripts loading at the same moment make the sound late and choppy.
const LONGEST = 10;
const pause = ms => new Promise(ok => setTimeout(ok, ms));

/** Opens the pages again after a change, without the opening. */
function reopen() { try { sessionStorage.setItem('quiet', '1'); } catch (e) { /* shown once more */ } location.reload(); }

/** The video player's library is big, so it comes after the opening, or when a video needs it. */
let shakaComing = null;
const needShaka = () => shakaComing = shakaComing || new Promise(ok => { const s = h('script'); s.src = '/shaka.js'; s.onload = s.onerror = ok; document.head.append(s); });

const opening = (async () => {
  const el = document.getElementById('splash'), say = document.getElementById('press'), page = document.documentElement;
  let quiet = false;
  try { quiet = sessionStorage.getItem('quiet') === '1'; sessionStorage.removeItem('quiet'); } catch (e) { /* no storage */ }
  if (quiet) { el.remove(); return; }
  page.classList.add('opening');
  // Presses never cut the sound: the TV can send more than one, such as the OK that allowed the computer to connect.
  let presses = 0, pressed;
  const press = new Promise(ok => pressed = ok);
  const hit = e => { e.stopPropagation(); e.preventDefault(); if (e.type === 'keyup' || e.repeat) return; presses++; pressed(true); };
  const kinds = ['keydown', 'keyup', 'click'];
  kinds.forEach(k => addEventListener(k, hit, true));
  try {
    const s = await api('state').catch(() => ({}));
    if (s.opening) await sound(s.opening, say, press, () => presses); else await Promise.race([pause(1700), press]);
  } catch (e) { report('صوت الافتتاح: ' + (e && e.message || e)); await pause(1000); }
  say.textContent = '';
  page.classList.remove('opening');
  if (top_()) enter(top_());
  el.classList.add('out');
  await pause(500);
  kinds.forEach(k => removeEventListener(k, hit, true));
  el.remove();
})();

/** Plays the whole sound from memory, once the browser lets it. */
async function sound(url, say, press, presses) {
  const from = performance.now(), ctx = new AudioContext({ latencyHint: 'playback' });
  try {
    const coming = fetch(url).then(r => r.arrayBuffer()).then(b => ctx.decodeAudioData(b));
    coming.catch(() => {});
    const running = () => ctx.resume().then(() => true, () => false);
    let blocks = false;
    try { blocks = localStorage.getItem('blocks') === '1'; } catch (e) { /* no storage */ }
    let on = await Promise.race([running(), pause(blocks ? 100 : 500).then(() => false)]);
    if (!on) {
      try { localStorage.setItem('blocks', '1'); } catch (e) { /* no storage */ }
      let done = false;
      press.then(() => done = true);
      await Promise.race([press, pressForMe(say, () => done)]);
      say.textContent = '';
      if (!done) { report('صوت الافتتاح: لم يُضغط OK'); return; }
      on = await Promise.race([running(), pause(2000).then(() => false)]);
      if (!on) { report('صوت الافتتاح: بقي ممنوعًا بعد الضغط'); return; }
    }
    const data = await coming, node = ctx.createBufferSource(), long = Math.min(data.duration, LONGEST);
    node.buffer = data; node.connect(ctx.destination);
    const ended = new Promise(ok => node.onended = ok);
    // A moment for the TV's speakers to open before the sound, and to empty after it.
    const begin = ctx.currentTime + .3, late = Math.round(performance.now() - from + 300);
    node.start(begin, 0, long);
    await Promise.race([ended, pause((long + 4) * 1000)]);
    report('صوت الافتتاح: بدأ بعد ' + late + 'ms · ' + Math.min(long, ctx.currentTime - begin).toFixed(1) + '/' + data.duration.toFixed(1) + 's · ضغطات ' + presses());
    await pause(400);
  } finally { ctx.close().catch(() => {}); }
}

/** The computer presses OK through the TV's own network remote. Ends when that and a wait for the viewer both came to nothing. */
async function pressForMe(say, pressed) {
  const start = Date.now();
  let step = '', tries = 0;
  const ask = post => fetch('/api/ok', post ? { method: 'POST' } : {}).then(r => r.json()).then(o => o.step, () => 'failed');
  while (!pressed()) {
    if (step === '' || (step === 'pressed' && tries < 2)) { tries++; step = await ask(true); }
    while (!pressed() && (step === 'connecting' || step === 'asking')) {
      // The TV's question can stay for two minutes; the computer itself gives up sooner.
      say.textContent = step === 'asking' ? T('وافق على رسالة التلفاز ليعمل الصوت تلقائيًا (مرة واحدة فقط)', 'Allow the request on the TV to play the sound by itself (only once)') : '';
      await pause(250); step = await ask(false);
      if (Date.now() - start > 140000) step = 'failed';
    }
    if (pressed()) return;
    if (step === 'pressed') { await pause(1500); if (tries < 2 || pressed()) continue; }
    report('الضغط التلقائي على OK: ' + step);
    say.textContent = T('اضغط OK', 'Press OK');
    await pause(5000);
    return;
  }
}
