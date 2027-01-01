// Tests bridge.js with a pretend page: node --test tools/bridge.test.mjs
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import vm from 'node:vm';

const code = readFileSync(new URL('../app/src/main/assets/bridge.js', import.meta.url), 'utf8');

/** A page with just enough of a browser for the script. */
function page({ embedded = false } = {}) {
  const sent = [];
  const listeners = {};
  let now = 0;
  class Element {
    parentNode = null; parentElement = null; isConnected = true; width = 640; height = 360;
    classList = { add() {}, remove() {} };
    getBoundingClientRect() { return { width: this.width, height: this.height }; }
    attachShadow() { return {}; }
    contains(other) { return other === this; }
    matches() { return false; }
    querySelectorAll() { return []; }
    append() {}
  }
  class HTMLMediaElement extends Element { canPlayType() { return 'maybe'; } }
  class HTMLVideoElement extends HTMLMediaElement {
    paused = true; ended = false; muted = false; volume = 1; readyState = 4; currentTime = 0; duration = 3600;
    seekable = { length: 1, start: () => 0, end: () => 3600 };
    play() { this.paused = false; this.fire('play'); this.fire('playing'); return Promise.resolve(); }
    pause() { if (this.paused) return; this.paused = true; this.fire('pause'); }
    /** Plays on for some seconds. */
    run(seconds = 1) { now += seconds * 1000; this.currentTime += seconds; this.fire('timeupdate'); }
    load() { this.paused = true; this.currentTime = 0; this.fire('emptied'); }
    fire(type) { listeners[type]?.forEach((f) => f({ type, target: this })); }
    matches(selector) { return selector === 'video'; }
  }
  const port = { postMessage: (text) => sent.push(JSON.parse(text)) };
  const metas = {};
  const document = {
    title: 'First', fullscreenElement: null, frames: [],
    createElement: () => new Element(), head: new Element(), documentElement: new Element(),
    addEventListener: (type, f) => (listeners[type] ??= []).push(f),
    querySelector: (selector) => {
      const value = selector.includes('og:image') ? metas.image : metas.icon;
      return value ? { getAttribute: () => value } : null;
    },
    querySelectorAll: (selector) => (selector === 'iframe' ? document.frames : []),
  };
  const window = {
    salonPort: port, document, navigator: { userActivation: { isActive: false } }, location: { href: 'https://films.test/a' },
    performance: { now: () => now }, addEventListener: document.addEventListener, innerWidth: 960, innerHeight: 540,
    Element, HTMLMediaElement, HTMLVideoElement, URL, setTimeout: (f) => f(), scrollY: 0,
    MutationObserver: class { observe() {} },
  };
  window.window = window;
  window.top = embedded ? {} : window;
  vm.runInNewContext(code, window);
  return {
    sent, document, metas, window,
    video: (more) => Object.assign(new HTMLVideoElement(), more),
    frame: (width, height, name) => Object.assign(new Element(), {
      width, height, clientWidth: width, clientHeight: height, checkVisibility: () => true,
      requestFullscreen() { document.full = name; return Promise.resolve(); },
    }),
    command: (message) => port.onmessage({ data: JSON.stringify(message) }),
    event: (type) => listeners[type].forEach((f) => f({ type })),
    /** The user clicks on something that calls this. */
    click(action) { window.navigator.userActivation.isActive = true; action(); window.navigator.userActivation.isActive = false; },
    wait(seconds) { now += seconds * 1000; },
    get last() { return sent.filter((m) => m.t === 'video').at(-1); },
  };
}

test('a film keeps the address where it started', () => {
  const p = page();
  const film = p.video({ duration: 100 });
  film.play();
  assert.deepEqual([p.last.n, p.last.a, p.last.s], [1, 'https://films.test/a', 'playing']);
  p.window.location.href = 'https://films.test/b';
  film.run();
  assert.equal(p.last.a, 'https://films.test/a');
  film.load();
  assert.deepEqual([p.last.a, p.last.s], ['https://films.test/a', 'ended']);
  const before = p.sent.length;
  film.fire('volumechange');
  assert.equal(p.sent.length, before, 'nothing to tell before the next film starts');
  film.play();
  assert.deepEqual([p.last.n, p.last.a], [2, 'https://films.test/b']);
});

test('also when it was not the main video at first', () => {
  const p = page();
  const big = p.video({ width: 900 });
  const small = p.video({ duration: 50 });
  big.play();
  small.play();
  p.window.location.href = 'https://films.test/b';
  big.load();
  small.run();
  assert.deepEqual([p.last.d, p.last.a], [50, 'https://films.test/a']);
});

test('an embedded frame does not know the address of the page', () => {
  const p = page({ embedded: true });
  p.video().play();
  assert.equal('a' in p.last, false);
});

test('a teaser does not take over', () => {
  const p = page();
  const film = p.video({ duration: 100 });
  const teaser = p.video({ duration: 7, muted: true, width: 960 });
  teaser.play();
  assert.equal(p.last.d, 7);
  film.play();
  assert.equal(p.last.d, 100, 'sound wins');
  teaser.run();
  film.pause();
  teaser.run();
  teaser.load();
  teaser.play();
  assert.deepEqual([p.last.d, p.last.s], [100, 'paused']);
  p.video({ duration: 8 }).play();
  assert.equal(p.last.d, 8, 'an advert with sound, while the site holds the film');
});

test('a video that the user paused stays the main one until the user starts another', () => {
  const p = page();
  const film = p.video({ duration: 100 });
  const other = p.video({ duration: 50, width: 900 });
  film.play();
  p.command({ c: 'toggle' });
  assert.deepEqual([p.last.s, p.last.u], ['paused', true]);
  other.play();
  other.run();
  assert.equal(p.last.d, 100);
  other.pause();
  p.click(() => other.play());
  assert.deepEqual([p.last.d, p.last.u], [50, true]);
  p.click(() => other.pause());
  assert.deepEqual([p.last.s, p.last.u], ['paused', true]);
  film.play();
  assert.equal(p.last.d, 50);
  p.command({ c: 'toggle' });
  assert.deepEqual([p.last.d, p.last.s], [50, 'playing']);
});

test('the key press of the app is not a click', () => {
  const p = page();
  const film = p.video({ duration: 100, requestFullscreen: () => Promise.resolve() });
  film.play();
  p.command({ c: 'full' });
  p.click(() => film.pause());
  assert.equal(p.last.u, false);
  film.play();
  p.wait(6);
  p.click(() => film.pause());
  assert.equal(p.last.u, true);
});

test('in full screen only the video on the screen counts', () => {
  const p = page();
  const film = p.video({ duration: 100, width: 400 });
  const other = p.video({ duration: 50, width: 900 });
  film.play();
  other.play();
  assert.equal(p.last.d, 50);
  p.document.fullscreenElement = film;
  p.event('fullscreenchange');
  assert.deepEqual([p.last.d, p.last.e], [100, true]);
  other.run();
  film.pause();
  other.run();
  assert.equal(p.last.d, 100);
});

test('the frame that asked for the full screen gets it', () => {
  const p = page();
  p.document.frames = [p.frame(900, 600, 'advert'), p.frame(640, 360, 'player')];
  p.command({ c: 'fullframe', w: 640, h: 360 });
  assert.equal(p.document.full, 'player');
  p.command({ c: 'fullframe', w: 100, h: 100 });
  assert.equal(p.document.full, 'advert', 'without a match the largest');
});

test('the picture of the first film is not used for the next one', () => {
  const p = page();
  const image = () => { p.command({ c: 'meta' }); return p.sent.at(-1).image; };
  const go = (path, title) => { p.window.location.href = `https://films.test/${path}`; p.document.title = title; };
  p.metas.image = '/a.jpg';
  p.document.title = '';
  assert.equal(image(), 'https://films.test/a.jpg');
  p.document.title = 'First';
  assert.equal(image(), 'https://films.test/a.jpg', 'the title came later');
  go('a?t=60', 'First');
  assert.equal(image(), 'https://films.test/a.jpg', 'still the same film');
  go('b', 'Second');
  assert.equal(image(), '');
  assert.equal(image(), '');
  go('b?t=60', 'Second');
  assert.equal(image(), '');
  go('c', 'Third');
  p.metas.image = '/c.jpg';
  assert.equal(image(), 'https://films.test/c.jpg');
});
