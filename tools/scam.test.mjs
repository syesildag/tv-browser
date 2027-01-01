// Tests in a real Chrome that bridge.js removes fake "not a robot" layers: node --test tools/scam.test.mjs
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, before, describe, test } from 'node:test';

const CHROME = process.env.CHROME || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';
const skip = !existsSync(CHROME) && 'Chrome is not installed';
const bridge = readFileSync(new URL('../app/src/main/assets/bridge.js', import.meta.url), 'utf8');

/** Counts the frames in which the question is painted. A new ResizeObserver reports last, just before painting. */
const counter = `if (window === window.top) window.shown = 0;
  window.watch = (root) => {
    const next = () => {
      const last = new ResizeObserver(() => {
        last.disconnect();
        const title = root.querySelector('h2');
        if (title?.checkVisibility({ opacityProperty: true, visibilityProperty: true })) window.top.postMessage('shown', '*');
      });
      if (document.documentElement) last.observe(document.documentElement);
      requestAnimationFrame(next);
    };
    requestAnimationFrame(next);
  };
  if (window === window.top) addEventListener('message', (event) => { if (event.data === 'shown') window.shown++; });
  watch(document);`;

/** Plays the app's part: answers "hello" as PageView.kt does when the ad blocker is on for the site. */
const inject = (on) => `window.salonPort = { postMessage(text) {
  if (${on} && JSON.parse(text).t === 'hello') setTimeout(() => this.onmessage({ data: '{"c":"hide","css":"","names":false}' }));
} };\n${bridge}`;

const QR = `<img width="430" height="430" src="data:image/svg+xml,${encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 9 9"><path d="M0 0h3v3H0zM6 0h3v3H6zM0 6h3v3H0z"/></svg>')}">`;
const ASK = '<h2>Confirm you\'re not a robot</h2>';
const FULL = 'position:fixed;inset:0;z-index:2147483647;background:#ffffffdd;text-align:center';
const SITE = '<div id="site"><h1>Films</h1><button id="middle" style="position:absolute;left:0;top:0;width:100vw;height:100vh">Play</button></div>';
const PAGES = {
  '/plain': `${SITE}<div id="x" style="${FULL}">${ASK}${QR}<b>×</b></div>`,
  '/late': `${SITE}<script>setTimeout(() => document.body.insertAdjacentHTML('beforeend', ${JSON.stringify(`<div id="x" style="${FULL}">${ASK}${QR}</div>`)}), 900)</script>`,
  '/backdrop': `${SITE}<div id="back" style="${FULL}"></div><div style="${FULL};background:none"><div id="x">${ASK}${QR}</div></div>`,
  '/shadow': `${SITE}<div id="x"></div><script>x.attachShadow({ mode: 'closed' }).innerHTML = ${JSON.stringify(`<style>p{color:red}</style><div style="${FULL}">${ASK}${QR}</div>`)}</script>`,
  '/blank-frame': `${SITE}<iframe id="x" style="${FULL};width:100%;height:100%"></iframe><script>x.contentDocument.body.innerHTML = ${JSON.stringify(ASK + QR)}</script>`,
  '/frame': `${SITE}<div id="x" style="${FULL}"><iframe src="http://ads.localhost:PORT/advert" style="width:100%;height:100%"></iframe></div>`,
  '/frames': `${SITE}<div id="x" style="${FULL}"><iframe src="http://ads.localhost:PORT/nest" style="width:100%;height:100%"></iframe></div>`,
  '/nest': '<iframe src="http://more.localhost:PORT/advert" style="width:100%;height:95vh"></iframe>',
  '/advert': ASK + QR,
  '/french': `${SITE}<div id="x" style="${FULL}"><h2>Confirmez que vous n’êtes pas un robot</h2>${QR}</div>`,
  '/again': `${SITE}<script>setInterval(() => { if (!window.x?.checkVisibility()) { window.x?.remove(); document.body.insertAdjacentHTML('beforeend', ${JSON.stringify(`<div id="x" style="${FULL}">${ASK}${QR}</div>`)}); } }, 1700)</script>`,
  '/slow-picture': `${SITE}<script>setTimeout(() => document.body.insertAdjacentHTML('beforeend', ${JSON.stringify(`<div id="x" style="${FULL}">${ASK}<img src="/picture"></div>`)}), 900)</script>`,
  '/ready-made': `${SITE}<div id="x" style="${FULL};display:none">${ASK}${QR}</div><script>setTimeout(() => { x.style.display = 'block'; }, 900)</script>`,
  '/late-shadow': `${SITE}<div id="x"></div><script>const root = x.attachShadow({ mode: 'closed' }); setTimeout(() => { root.innerHTML = ${JSON.stringify(`<div style="${FULL}">${ASK}${QR}</div>`)}; watch(root); }, 900)</script>`,
  '/late-blank-frame': `${SITE}<script>setTimeout(() => { document.body.insertAdjacentHTML('beforeend', '<iframe id="x" style="${FULL};width:100%;height:100%"></iframe>'); setTimeout(() => { x.contentDocument.body.innerHTML = ${JSON.stringify(ASK + QR)}; watch(x.contentDocument); }, 200); }, 900)</script>`,
  '/late-frame': `${SITE}<script>setTimeout(() => document.body.insertAdjacentHTML('beforeend', ${JSON.stringify(`<div id="x" style="${FULL}"><iframe src="http://ads.localhost:PORT/late-advert" style="width:100%;height:100%"></iframe></div>`)}), 300)</script>`,
  '/late-advert': `<script>setTimeout(() => { document.body.innerHTML = ${JSON.stringify(ASK + QR)}; }, 900)</script>`,
  // These must stay.
  '/real-check': `<div id="x" style="${FULL}"><iframe src="http://www.recaptcha.net:PORT/advert" style="width:100%;height:100%"></iframe></div>`,
  '/no-picture': `<div id="x" style="${FULL}">${ASK}<button>Continue</button></div>`,
  '/over-player': `<div style="${FULL}"><video id="x" style="width:100%;height:100%"></video><div id="ad" style="${FULL}">${ASK}${QR}</div></div>`,
  '/login': `<div id="x" style="${FULL}"><h2>Scan this code to sign in</h2>${QR}</div>`,
  '/captcha': `<div id="x" style="${FULL}"><h2>Confirm you're not a robot</h2>${QR}<input placeholder="Type the letters"></div>`,
  '/widget': `<div id="x" style="${FULL}">${ASK}<iframe src="http://check.localhost:PORT/login" style="width:430px;height:430px"></iframe></div>`,
  '/film': `<div id="x" style="${FULL}"><h2>I'm Not a Robot</h2>${QR}</div>`,
  '/article': `<div id="x">${ASK}${QR}</div>`,
  '/player': `<iframe id="x" src="http://player.localhost:PORT/plain" style="width:900px;height:520px"></iframe>`,
};

let chrome, server, port, profile, socket;
let next = 0;
const calls = new Map();
const call = (method, params = {}, sessionId) => new Promise((resolve, reject) => {
  calls.set(++next, { resolve, reject });
  socket.send(JSON.stringify({ id: next, method, params, sessionId }));
});

before(async () => {
  if (skip) return;
  server = createServer((request, response) => {
    if (request.url === '/picture') {
      response.setHeader('Content-Type', 'image/svg+xml');
      return setTimeout(() => response.end('<svg xmlns="http://www.w3.org/2000/svg" width="430" height="430"><path d="M0 0h99v99H0z"/></svg>'), 600);
    }
    response.setHeader('Content-Type', 'text/html; charset=utf-8');
    response.end(`<!doctype html><body>${(PAGES[request.url] ?? '').replaceAll('PORT', port)}`);
  });
  await new Promise((done) => server.listen(0, '127.0.0.1', done));
  port = server.address().port;
  profile = mkdtempSync(join(tmpdir(), 'salon-chrome-'));
  // One process for all frames, as in the TV's web engine, so that the script reaches every frame.
  chrome = spawn(CHROME, ['--headless=new', '--remote-debugging-port=0', `--user-data-dir=${profile}`, '--no-first-run',
    '--window-size=960,640', '--host-resolver-rules=MAP *.recaptcha.net 127.0.0.1', '--disable-site-isolation-trials', '--disable-features=IsolateOrigins,site-per-process', 'about:blank']);
  const address = await new Promise((found, failed) => {
    let text = '';
    chrome.stderr.on('data', (part) => { const m = /ws:\/\/\S+/.exec(text += part); if (m) found(m[0]); });
    chrome.on('exit', () => failed(new Error(text)));
  });
  socket = new WebSocket(address);
  await new Promise((done) => { socket.onopen = done; });
  socket.onmessage = ({ data }) => {
    const answer = JSON.parse(data);
    const waiting = calls.get(answer.id);
    if (answer.error) waiting?.reject(new Error(answer.error.message)); else waiting?.resolve(answer.result);
  };
});
after(async () => {
  if (skip) return;
  const gone = new Promise((done) => chrome.once('exit', done));
  chrome.kill();
  await gone;
  server.closeAllConnections();
  server.close();
  rmSync(profile, { recursive: true, force: true, maxRetries: 5 });
});

/** Opens a page, waits, and answers an expression. */
async function look(path, expression, on = true) {
  const { targetId } = await call('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await call('Target.attachToTarget', { targetId, flatten: true });
  await call('Page.enable', {}, sessionId);
  // Without this, Chrome does not run the script in pages that have no script themselves.
  await call('Runtime.enable', {}, sessionId);
  await call('Page.addScriptToEvaluateOnNewDocument', { source: `${inject(on)}\n${counter}` }, sessionId);
  await call('Page.navigate', { url: `http://films.localhost:${port}${path}` }, sessionId);
  await new Promise((done) => setTimeout(done, 2_500));
  const { result } = await call('Runtime.evaluate', { expression, returnByValue: true }, sessionId);
  await call('Target.closeTarget', { targetId });
  return result.value;
}
const MIDDLE = 'document.elementFromPoint(innerWidth / 2, innerHeight / 2)?.id';
const VISIBLE = "document.getElementById('x').checkVisibility()";
const VISIBLE_AT_LAST = "document.getElementById('x').checkVisibility({ opacityProperty: true })";

// The pages mostly wait, so they are opened together.
describe('fake checks', { concurrency: 8 }, () => {
  for (const path of ['/plain', '/late', '/backdrop', '/shadow', '/blank-frame', '/frame', '/frames', '/french', '/again', '/slow-picture', '/ready-made', '/late-shadow', '/late-blank-frame', '/late-frame']) {
    test(`the fake check goes away and the page below can be used: ${path}`, { skip }, async () => {
      assert.equal(await look(path, MIDDLE), 'middle');
    });
  }

  for (const path of ['/login', '/captcha', '/widget', '/film', '/article', '/player', '/over-player', '/real-check', '/no-picture']) {
    test(`this stays: ${path}`, { skip }, async () => {
      assert.equal(await look(path, VISIBLE_AT_LAST), true);
    });
  }

  for (const path of ['/late', '/again', '/slow-picture', '/ready-made', '/late-shadow', '/late-blank-frame', '/late-frame']) {
    test(`the fake check is not even seen for a moment: ${path}`, { skip }, async () => {
      assert.equal(await look(path, 'shown'), 0);
    });
  }

  test('the counter of these tests works', { skip }, async () => {
      const paths = ['/late', '/late-shadow', '/late-blank-frame', '/late-frame'];
      const counts = await Promise.all(paths.map((path) => look(path, 'shown', false)));
      assert.ok(Math.min(...counts) > 10, String(counts));
  });

  test('a layer over a player goes away without the player', { skip }, async () => {
    assert.equal(await look('/over-player', "document.getElementById('ad').checkVisibility()"), false);
  });

  test('nothing is removed where the user switched the ad blocker off', { skip }, async () => {
    assert.equal(await look('/plain', VISIBLE, false), true);
  });
});
