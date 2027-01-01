// Runs at the start of every page and every embedded frame. Talks to PageView.kt.
// The page can see `salonPort` too, so the app treats every message as untrusted.
(() => {
  'use strict';
  const port = window.salonPort;
  if (!port || window.__salon) return;
  Object.defineProperty(window, '__salon', { value: true });
  const send = (message) => port.postMessage(JSON.stringify(message));
  const top = window === window.top;

  // This TV has no AV1 hardware. Saying so makes sites send H.264 or VP9, which it plays smoothly.
  const av1 = (type) => /av01|av1/i.test(String(type));
  for (const source of [window.MediaSource, window.ManagedMediaSource]) {
    if (!source || !source.isTypeSupported) continue;
    const original = source.isTypeSupported.bind(source);
    source.isTypeSupported = (type) => !av1(type) && original(type);
  }
  const canPlay = HTMLMediaElement.prototype.canPlayType;
  HTMLMediaElement.prototype.canPlayType = function (type) {
    return av1(type) ? '' : canPlay.call(this, type);
  };
  if (navigator.mediaCapabilities) {
    const info = navigator.mediaCapabilities.decodingInfo.bind(navigator.mediaCapabilities);
    navigator.mediaCapabilities.decodingInfo = (config) =>
      config && config.video && av1(config.video.contentType)
        ? Promise.resolve({ supported: false, smooth: false, powerEfficient: false, configuration: config })
        : info(config);
  }

  // Hiding adverts

  const style = document.createElement('style');
  const addStyle = (css) => {
    if (!css) return;
    style.append(css);
    if (!style.isConnected) (document.head || document.documentElement)?.append(style);
  };
  const seen = new Set();
  let newClasses = [];
  let newIds = [];
  let waiting = false;
  const note = (name, kind, list) => {
    const key = kind + name;
    if (!name || name.length > 100 || seen.has(key) || /\s/.test(name)) return;
    seen.add(key);
    list.push(name);
  };
  const look = (element) => {
    if (element.id) note(String(element.id), '#', newIds);
    for (const name of element.classList) note(name, '.', newClasses);
  };
  const report = () => {
    waiting = false;
    while (newClasses.length || newIds.length) {
      send({ t: 'names', c: newClasses.splice(0, 1500).join('\n'), i: newIds.splice(0, 1500).join('\n') });
    }
  };
  const later = () => {
    if (waiting) return;
    waiting = true;
    setTimeout(report, 300);
  };
  const watchNames = () => {
    const all = (root) => {
      look(root);
      for (const element of root.querySelectorAll('[class],[id]')) look(element);
    };
    if (document.documentElement) all(document.documentElement);
    new MutationObserver((changes) => {
      for (const change of changes) {
        if (change.type === 'attributes') look(change.target);
        else for (const node of change.addedNodes) if (node.nodeType === 1) all(node);
      }
      if (newClasses.length || newIds.length) later();
    }).observe(document, { subtree: true, childList: true, attributes: true, attributeFilter: ['class', 'id'] });
    later();
  };

  // Fake "confirm you're not a robot" layers with a QR code. Their addresses change daily, so they are
  // known by their looks: a floating layer with few words, a large square picture and nothing to fill in.

  const shadows = new WeakMap(); // also the closed ones, filled by attachShadow below
  const ASKS = /confirm|prove|verif|scan|prouve|vérifi/;
  const ROBOT = /notarobot|notabot|arehuman|rehuman|pasunrobot|êteshumain/;
  const SCAM = 'salon-fake-check';

  const floats = (element) => {
    const style = getComputedStyle(element);
    return style.position === 'fixed' || (style.position !== 'static' && Number(style.zIndex) >= 1000);
  };
  /** The elements of a small part of the page, also in shadow roots and readable frames; null if it is large. */
  const partsOf = (root) => {
    const all = [root];
    for (let i = 0; i < all.length; i++) {
      const e = all[i];
      for (const from of [e, shadows.get(e) || e.shadowRoot, e.localName === 'iframe' && e.contentDocument?.body]) {
        if (from) all.push(...from.children);
      }
      if (all.length > 300) return null;
    }
    return all;
  };
  /** The letters in these elements; null if there is more than an advert needs. `known` is a frame that may be there. */
  const lettersOf = (parts, known) => {
    let text = '';
    for (const e of parts || []) {
      if (e.matches('video,form,input,textarea,select') || (e.localName === 'iframe' && e !== known && !e.contentDocument)) return null;
      if (e.matches('script,style,noscript')) continue;
      for (const from of [e, shadows.get(e) || e.shadowRoot, e.localName === 'iframe' && e.contentDocument?.body]) {
        for (const node of from ? from.childNodes : []) if (node.nodeType === 3) text += node.data;
      }
      if (text.length > 2000) return null;
    }
    text = text.replace(/[^\p{L}]/gu, '').toLowerCase();
    return parts && text.length < 250 ? text : null;
  };
  const isSquare = (element) => {
    const r = element.getBoundingClientRect();
    return r.width >= 150 && Math.abs(r.width - r.height) < r.width * 0.1 &&
      (element.matches('img,canvas,svg') || getComputedStyle(element).backgroundImage !== 'none');
  };
  const asks = (parts) => {
    const text = lettersOf(parts);
    return !!text && ASKS.test(text) && ROBOT.test(text);
  };
  const around = (element) => {
    const list = [];
    for (let e = element; e && e !== document.body && e !== document.documentElement; e = e.parentElement) list.push(e);
    return list;
  };
  const middle = () => document.elementsFromPoint(innerWidth / 2, innerHeight / 2);
  /** The layer with everything that belongs to it. `known` is the advert's frame, if it has one. */
  const wholeLayer = (layer, known) => {
    let whole = layer;
    for (const e of around(layer.parentElement)) {
      if (lettersOf(partsOf(e), known) === null || !(floats(e) || e.childElementCount === 1)) break;
      whole = e;
    }
    // An empty sheet below it would still dim the page and catch every click.
    const sheets = middle().filter((e) => {
      const r = e.getBoundingClientRect();
      return floats(e) && Number(getComputedStyle(e).zIndex) >= 1000 && !e.matches('iframe,video,img,canvas') && !e.childElementCount &&
        !e.textContent.trim() && r.width >= innerWidth * 0.9 && r.height >= innerHeight * 0.9;
    });
    return [whole, ...sheets];
  };
  const hide = (elements) => { for (const e of elements) e.style.setProperty('display', 'none', 'important'); };

  // A layer whose picture is still loading is made see-through until it is clear what it is.
  const PATIENCE = 1500;
  const doubted = new Map(); // element → since when, and its own opacity
  const doubt = (elements) => {
    const now = performance.now();
    for (const e of elements) {
      if (!doubted.has(e)) doubted.set(e, { since: now, own: e.style.opacity });
      if (now - doubted.get(e).since < PATIENCE) e.style.setProperty('opacity', '0', 'important');
    }
  };
  const trustAgain = (still) => {
    for (const [e, { since, own }] of doubted) {
      if (e.style.getPropertyPriority('opacity') && (!still.includes(e) || performance.now() - since >= PATIENCE)) e.style.opacity = own;
      if (!e.isConnected) doubted.delete(e);
    }
  };

  const tellParent = () => window.parent.postMessage(SCAM, '*');
  const lookForScam = () => {
    if (document.hidden || document.fullscreenElement || !document.body || innerWidth < 150) return;
    const still = [];
    const judge = (parts, layer) => {
      if (!asks(parts)) return false;
      const sure = parts.some(isSquare);
      if (sure && layer !== document.body) hide(wholeLayer(layer));
      else { const all = layer === document.body ? [layer] : wholeLayer(layer); doubt(all); still.push(...all); }
      if (sure && layer === document.body) tellParent();
      return true;
    };
    const done = new Set();
    search: for (const hit of middle()) {
      const chain = around(hit);
      if (!chain.some((e) => floats(e) || shadows.has(e) || e.shadowRoot)) continue;
      for (const e of chain) {
        if (done.has(e)) break;
        done.add(e);
        const parts = partsOf(e);
        if (!parts) break;
        if ((chain.some(floats) || parts.some(floats)) && judge(parts, e)) break search;
      }
    }
    // The advert may fill a frame of its own; the page around it knows whether that frame floats.
    if (!top && !still.length) judge(partsOf(document.body), document.body);
    trustAgain(still);
  };

  // Changes are looked at just before they are painted, so that the layer is never seen.
  // On a large page one look takes this TV longer than a frame. Progress bars and the like change all the
  // time, so looks for such changes may only take a tenth of it; the timer below sees what they miss.
  let asked = false;
  let restUntil = 0;
  const lookSoon = (added) => {
    if (asked || (!added && performance.now() < restUntil)) return;
    asked = true;
    requestAnimationFrame(() => {
      asked = false;
      const start = performance.now();
      lookForScam();
      const end = performance.now();
      restUntil = end + (end - start) * 9;
    });
  };
  let watching = false;
  const CHANGES = { subtree: true, childList: true, attributes: true, attributeFilter: ['class', 'style', 'src'] };
  const changes = new MutationObserver((list) => {
    if (!watching) return;
    let added = false;
    let changed = false;
    for (const change of list) {
      if (change.type === 'attributes') changed = true;
      for (const node of change.addedNodes) {
        if (node.nodeType === 1) added = true;
        if (node.localName === 'iframe' && node.contentDocument) changes.observe(node.contentDocument, CHANGES);
      }
    }
    if (added || changed) lookSoon(added);
  });
  const watchScams = () => {
    // The real checks live in frames of their own.
    const host = location.hostname;
    if (/(^|\.)(recaptcha\.net|hcaptcha\.com|challenges\.cloudflare\.com)$/.test(host) ||
      (/(^|\.)google\.com$/.test(host) && location.pathname.startsWith('/recaptcha/'))) return;
    addEventListener('message', (event) => {
      if (event.data !== SCAM) return;
      const frame = [...document.querySelectorAll('iframe')].find((f) => f.contentWindow === event.source);
      if (!frame) return;
      if (around(frame).some(floats)) hide(wholeLayer(frame, frame));
      else if (!top && lettersOf(partsOf(document.body), frame) === '') tellParent();
    });
    watching = true;
    changes.observe(document, CHANGES);
    lookForScam();
    setInterval(lookForScam, 500); // for what moves into view without a change to the page
  };

  // Videos

  let current = null; // the main video of this frame
  let lastReport = 0;
  let userPaused = false;
  let pausedByApp = false;
  let wanted = null; // the video that the user started with a click
  let filledAt = -Infinity;
  // The app sends a key press before `full`, which looks like a click for some seconds.
  const clicked = () => !!navigator.userActivation?.isActive && performance.now() - filledAt > 5000;
  const size = (element) => { const r = element.getBoundingClientRect(); return r.width * r.height; };
  const silent = (video) => video.muted || video.volume === 0;
  // Like contains(), but also looks inside shadow roots.
  const within = (outer, node) => {
    for (let n = node; outer && n; n = n.parentNode || n.host) if (n === outer) return true;
    return false;
  };

  // Which film each video plays, and the address where it started: a site may change the address
  // while the old film plays on.
  const films = new WeakMap();
  let count = 0;
  const RUNNING = ['playing', 'timeupdate', 'volumechange'];

  const tell = (state) => {
    const film = current && films.get(current);
    if (!film) return;
    lastReport = performance.now();
    send({
      t: 'video', s: state, n: film.number,
      a: top ? film.address : undefined,
      p: current.currentTime || 0,
      d: Number.isFinite(current.duration) ? current.duration : 0,
      m: silent(current),
      w: Math.round(current.getBoundingClientRect().width),
      f: window.innerWidth,
      k: current.seekable.length > 0 && current.seekable.end(current.seekable.length - 1) - current.seekable.start(0) > 30,
      u: current.paused ? userPaused : current === wanted,
      e: within(document.fullscreenElement, current),
    });
  };
  const tellNow = () => tell(current?.paused ? 'paused' : 'playing');

  // May this playing video become the main one? Watching.kt decides the same between frames.
  const takesOver = (video) => {
    if (!current || !current.isConnected || current.ended || !current.readyState) return true;
    const full = document.fullscreenElement;
    if (within(full, current) && (!current.paused || !within(full, video))) return false;
    if (current.paused && userPaused) return video === wanted && !silent(video);
    if (silent(video) !== silent(current)) return silent(current);
    return current.paused || size(video) > size(current);
  };
  const choose = (video) => {
    if (video === current) return;
    current = video;
    userPaused = false;
    lastReport = 0;
  };
  const onMedia = (event) => {
    const video = event.target;
    const type = event.type;
    if (!(video instanceof HTMLVideoElement)) return;
    if (type === 'play' && clicked()) wanted = video;
    if (RUNNING.includes(type) && !video.paused && !video.ended && video.readyState > 2) {
      if (!films.has(video)) films.set(video, { number: ++count, address: location.href });
      if (video !== current && takesOver(video)) choose(video);
    }
    if (video === current) {
      switch (type) {
        case 'play': userPaused = false; break;
        case 'timeupdate': if (performance.now() - lastReport > 900) tellNow(); break;
        case 'playing': case 'seeked': case 'volumechange': tellNow(); break;
        case 'pause':
          userPaused = !video.ended && (pausedByApp || clicked());
          pausedByApp = false;
          tell('paused');
          break;
        case 'ended': case 'emptied': tell('ended'); break;
      }
    }
    // What this video plays next is another film.
    if (type === 'ended' || type === 'emptied') films.delete(video);
  };
  const pause = () => {
    if (!current || current.paused) return;
    pausedByApp = true;
    current.pause();
  };
  const listen = (root) => {
    for (const type of ['play', 'playing', 'pause', 'ended', 'emptied', 'timeupdate', 'seeked', 'volumechange']) {
      root.addEventListener(type, onMedia, true);
    }
  };
  listen(document);
  // Events of videos inside shadow roots do not reach the document.
  const attach = Element.prototype.attachShadow;
  Element.prototype.attachShadow = function (options) {
    const root = attach.call(this, options);
    shadows.set(this, root);
    changes.observe(root, CHANGES);
    listen(root);
    return root;
  };
  addEventListener('pagehide', () => tell('ended'));

  // The outermost element with the video's size: it holds subtitles and buttons too.
  const frameOf = (video) => {
    const own = video.getBoundingClientRect();
    let best = video;
    for (let e = video.parentElement; e && e !== document.body && e !== document.documentElement; e = e.parentElement) {
      const r = e.getBoundingClientRect();
      if (Math.abs(r.width - own.width) < own.width * 0.03 && Math.abs(r.height - own.height) < own.height * 0.03) best = e;
    }
    return best;
  };
  const FULL = 'salon-full-video';
  document.addEventListener('fullscreenchange', () => {
    const full = document.fullscreenElement;
    for (const old of document.querySelectorAll('.' + FULL)) if (!full) old.classList.remove(FULL);
    // The video that fills the screen is the main one, whatever else plays.
    if (full && !within(full, current)) {
      const videos = full.matches('video') ? [full] : [...full.querySelectorAll('video')];
      const best = videos.filter((v) => films.has(v)).sort((a, b) => a.paused - b.paused || size(b) - size(a))[0];
      if (best) choose(best);
    }
    if (full && current && full !== current && full.contains(current)) current.classList.add(FULL);
    if (current && !current.ended) tellNow();
  });

  const commands = {
    hide: (m) => {
      addStyle(m.css);
      if (m.names) watchNames();
      watchScams();
    },
    css: (m) => addStyle(m.css),
    toggle: () => { if (current?.paused) current.play().catch(() => {}); else pause(); },
    pause,
    seek: (m) => {
      if (!current || !current.seekable.length) return;
      const first = current.seekable.start(0);
      const last = current.seekable.end(current.seekable.length - 1);
      current.currentTime = Math.min(Math.max(m.p, first), Math.max(first, last - 0.5));
    },
    full: () => {
      filledAt = performance.now();
      if (!current || document.fullscreenElement) return;
      frameOf(current).requestFullscreen({ navigationUI: 'hide' }).catch(() => { if (!top) send({ t: 'nofull', w: innerWidth, h: innerHeight }); });
    },
    // The embedded player may not fill the screen, so the page around it enlarges the whole frame.
    // It is found by the size that it reported; without a match, the largest one is taken.
    fullframe: (m) => {
      if (document.fullscreenElement) return;
      const near = (a, b) => Math.abs(a - b) <= 2;
      const visible = [...document.querySelectorAll('iframe')].filter((f) => size(f) > 0 && f.checkVisibility({ visibilityProperty: true }));
      const same = visible.filter((f) => near(f.clientWidth, m.w) && near(f.clientHeight, m.h));
      const best = (same.length ? same : visible).sort((a, b) => size(b) - size(a))[0];
      best?.requestFullscreen({ navigationUI: 'hide' }).catch(() => {});
    },
    meta: () => { if (top) sendMeta(); },
  };
  port.onmessage = (event) => {
    const message = JSON.parse(event.data);
    commands[message.c]?.(message);
  };
  send({ t: 'hello' });

  addStyle(`.${FULL}{position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;` +
    'max-width:none!important;max-height:none!important;object-fit:contain!important;transform:none!important}\n');

  if (!top) return;

  // The picture and icon for bookmarks

  let last = {};
  let before = {}; // the same for the address before this one
  const read = (selector, name) => {
    const value = document.querySelector(selector)?.getAttribute(name);
    try { return value ? new URL(value, location.href).href.slice(0, 2000) : ''; } catch { return ''; }
  };
  const sendMeta = () => {
    const image = read('meta[property="og:image"],meta[name="twitter:image"]', 'content');
    const title = document.title;
    // Sites that change the address without loading often leave the picture of the first film there.
    const address = location.href;
    if (address !== last.address) before = last;
    const good = image !== before.image || (title === before.title && before.good);
    last = { address, image, title, good };
    send({
      t: 'meta',
      a: address,
      image: good ? image : '',
      icon: read('link[rel="apple-touch-icon"],link[rel~="icon"][sizes="192x192"],link[rel~="icon"]', 'href'),
    });
  };
  addEventListener('load', () => setTimeout(sendMeta, 500));

  // Helpers for the pointer, called by the app with page coordinates

  const CLICK = 'a[href],button,input,select,textarea,label,summary,video,[role=button],[role=link],[role=tab],[onclick],[tabindex]';
  const clickable = (x, y) => {
    const e = document.elementFromPoint(x, y);
    return !!e && (!!e.closest(CLICK) || getComputedStyle(e).cursor === 'pointer');
  };
  Object.defineProperty(window, '__salonNear', {
    value: (x, y) => {
      if (clickable(x, y)) return null;
      for (const r of [12, 24, 38]) for (let i = 0; i < 8; i++) {
        const px = x + r * Math.cos(i * Math.PI / 4), py = y + r * Math.sin(i * Math.PI / 4);
        if (clickable(px, py)) return [px, py];
      }
      return null;
    },
  });
  Object.defineProperty(window, '__salonCanScrollUp', {
    value: (x, y) => {
      if (scrollY > 0) return true;
      for (let e = document.elementFromPoint(x, y); e && e !== document.documentElement; e = e.parentElement) {
        if (e.scrollTop > 0 && e.scrollHeight > e.clientHeight) return true;
      }
      return false;
    },
  });
})();
