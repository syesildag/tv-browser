# Salon: a video browser for the TV (design)

Date: 2026-12-30. Status: approved and built on 2026-12-30. Differences found while building are included below.

## What it is and why

A small web browser for one Android TV, made for watching videos on websites with the TV remote.
It should be faster and nicer to use than TV Bro, block ads from the first launch, and let the
owner bookmark any address.

## Decided by the owner

- The main use is watching videos.
- An ad blocker is built in, and its lists update automatically once a day.
- Any URL can be bookmarked.
- The result is an APK installed on this TV.
- Approach A: a new app on Android's own web engine (see Approaches).

Everything else in this document is the builder's proposal.

## The TV

| | |
|---|---|
| Model | Xiaomi MiTV-MSSP3, MediaTek m7322, 4 cores, 32-bit (armeabi-v7a) |
| System | Android 11 (API 30), interface in French |
| Memory | 1.9 GB in total, about 670 MB available after a restart; 192 MB Java heap per app |
| Web engine | Android System WebView 141 |
| Screen | 1920x1080 at 60 Hz, density 320 (960x540 dp) |
| Hardware video | H.264, HEVC, VP9. AV1 is software only |
| Protected video | Widevine and PlayReady are present; the security level is not checked yet |

## What it does

### Start screen

```
  Search or address                                    (mic)

  Bookmarks
  [ arte.tv ]  [ france.tv ]  [ ...     ]  [ + Add ]

  Continue watching
  [ picture, title, progress bar ]  [ ... ]
```

- Opens on the first bookmark, so one press of OK is enough.
- Typing something that is not an address searches the web. Default: DuckDuckGo, can be changed.
- The microphone uses the TV's own speech input if there is one; otherwise it is hidden.
- Dark, large text, clear focus outline. French or English, following the TV.

### Bookmarks

- **Save** in the page bar stores the exact address, the title and a picture (the page's own
  preview picture, else its icon, else its first letter on a colour).
- **+ Add** on the start screen lets the owner type an address.
- Holding OK on a tile: open, rename, change address, move, delete. Delete asks first.
- Saving an address twice updates the existing bookmark.
- The app also accepts links from other apps, so the Mac remote can open an address in it.

### Page

- Arrows move a pointer that speeds up when held, scrolls at the edges and is drawn towards
  nearby buttons and links. OK clicks.
- The page bar appears with Up at the top of the page, or by holding Back:
  back, reload, start screen, address, Save, and a shield with the number of blocked items.
- Back: leaves full screen, then closes the bar, then goes to the previous page, then to the
  start screen.

### Video

- When a video of a useful size plays with sound, it goes full screen by itself. The owner can
  turn this off. Pressing Back returns to the page and does not trigger it again for that video.
- Full screen: Left/Right skip 10 seconds (more when held), OK and Play/Pause pause, and a thin
  progress bar shows briefly. In live video, Left/Right do nothing unless the stream can seek.
- The screen saver stays off while a video plays.
- Continue watching keeps the last 12 videos: address, title, picture, position. A video is
  removed at 95 %. Live video is not listed. Items can be removed one by one or all at once.

### Ad blocking

- On from the first launch, with EasyList, EasyPrivacy and Liste FR inside the APK.
- Blocks requests, hides the empty spaces, stops pop-ups and new windows that the site opens
  on its own, and blocks jumps to known ad pages.
- A click that opens a new window: same site opens in the same view; another site asks first.
- The shield menu turns blocking off for this site and remembers it.
- Lists update by themselves once a day, even when the app is closed. If the TV was off or
  offline, the update runs the next time it can. It never runs while a video plays in the app.
- Settings show the date of the last update and an "Update now" button.
- If an update fails or is damaged, the previous lists stay in use and it tries again later.

## Not included

- Tabs, sync, accounts, extensions, a download manager, passwords, and support for other TVs.
- Netflix, Prime Video and similar: their own apps on the TV are better.

## Known limits, to say openly

- Ads inside the video stream itself usually cannot be blocked.
- Some sites refuse to play when they detect a blocker. The shield menu is the answer.
- Google usually refuses sign-in inside this kind of browser.
- The web engine is the one TV Bro uses, so a heavy site is still heavy.
- It has no effect on other apps, such as YouTube or TF1+.

## It would be a failure if

- it feels slower than TV Bro on the same page;
- a video site that works in TV Bro does not work here even with blocking off;
- the owner gets stuck somewhere with the remote and cannot get out with Back.

## How we know it is better

Measured on the TV against TV Bro 3.2.0, same pages, three runs each, middle value:

| Measure | Goal |
|---|---|
| Cold start to a usable start screen | under 1.5 s, and faster than TV Bro |
| Memory with the same page open | lower than TV Bro |
| Page load on arte.tv and france.tv | not slower than TV Bro with its blocker on |
| Dropped frames in a 1080p video over 2 minutes | under 1 % |
| Time to load the ad lists at start | under 300 ms, without delaying the start screen |
| Every screen usable with arrows, OK and Back only | yes |

If a goal is missed, the real number is reported.

Results on 2026-12-30, version 1.0, middle values. Pages had been opened before in both browsers.

| Measure | Salon | TV Bro 3.2.0 |
|---|---|---|
| Cold start (3 runs) | 0.62 s | 1.39 s |
| Memory, 1080p test page | 155 MB after 40 s, 180 MB after 2 minutes | 225 MB after 40 s |
| arte.tv, main picture appears | 0.8 s (3 runs) | 1.7 s (2 runs) |
| france.tv, main picture appears (3 runs) | 1.7 s | 1.9 s |
| Dropped frames, 1080p | 0 of 3,733 in 2 minutes | 2 of 1,021 in 34 s |
| Loading the ad lists | about 70 ms; 1.5 s once, at the first start | not measured |

Page loads were measured before the review fixes, the rest of the Salon column (except the 155 MB) after them.

## How it is built

- Kotlin with plain Android views; no Compose and no large UI libraries. Minimum API 30,
  armeabi-v7a only.
- **One** live WebView. Leaving a page for the start screen closes it, which frees the most memory. If the engine's process is
  killed for memory, the app reloads the page instead of closing.

| Part | Job |
|---|---|
| `home` | Start screen, bookmark tiles, continue watching |
| `page` | WebView, pointer, page bar, Back rules |
| `player` | Full screen, remote keys, progress bar, saved position |
| `blocker` | Kotlin side of the ad blocker: lists, updates, per-site switch, counter |
| `blocker-native` | Rust library around Brave's `adblock` crate (0.14.x, MPL-2.0), called through JNI |
| `store` | Bookmarks, history of videos, settings in one SQLite file (no Room) |

- Requests are checked in `shouldInterceptRequest`. WebView does not give the request type, so it
  is worked out from the main-frame flag, the `Accept` header and the file ending; when unsure,
  the type is "other". The main page itself is never blocked there.
- Lists are compiled once and saved in the engine's own cache format. That format is only valid
  for one version of the crate, so the cache name contains the version and is rebuilt after an
  update. Until the lists are ready, page loading waits at most 500 ms
  (15 s on the very first start, when the TV prepares the lists itself in about 2 s).
- The daily update is an Android `JobScheduler` job (24 h, network needed, kept after a restart).
  It asks each server only for changes (`ETag`), so an unchanged list is not
  downloaded again. New lists are compiled at low priority into a new file, tested with a few
  known addresses, and only then replace the old one. An open page uses them from its next load.
- A short script added with `addDocumentStartJavaScript` runs in all frames, including embedded
  players. It reports AV1 as unsupported (`isTypeSupported`, `canPlayType`, `decodingInfo`),
  hides ad spaces, and reports and controls videos. It talks to the app with
  `addWebMessageListener`. Messages from pages are treated as untrusted: fixed set of message
  types, size limits, no way to read files, bookmarks or settings.
- `file://` access is off, mixed content is off, and certificate errors are shown, never ignored.
- Protected video is allowed per site after asking once. Camera, microphone and location requests
  from sites are refused.
- No analytics and no account. The app contacts only the sites visited, the search engine and the
  list servers.
- Licences of the Brave engine and the filter lists are shown in Settings.

## Building and installing

- Needed on the Mac: a JDK the Android build supports, the Android command-line tools with SDK
  and NDK, Gradle, and the Rust target `armv7-linux-androideabi`. Rust itself is already there.
- The APK is signed with a key made for this app and kept outside the project's code. Losing it
  means the app must be uninstalled, with its bookmarks, before a new version can be installed.
- Installed with adb next to TV Bro, which is not changed. USB debugging must be on.

## Testing

- On the Mac: address parsing, bookmarks, Back rules, request types, blocker decisions, damaged
  or missing lists, and updates (changed, unchanged, offline, interrupted).
- On the TV: a local test page with a video, a pop-up, an iframe player and fake ads; then
  arte.tv, france.tv and any site the owner names. Remote keys are sent with adb and checked with
  screenshots.

## Order of work

1. Page with pointer and Back rules, installed on the TV.
2. Ad blocker.
3. Video: full screen, remote keys, no AV1.
4. Start screen, bookmarks, continue watching.
5. Measurements against TV Bro, then fixes.

The owner can try it on the TV after each step.

## Approaches considered

- **A. New small app on Android's web engine with Brave's blocker (chosen).** Lightest, and every
  screen is made for video. More to build and test on real sites.
- **B. Rework TV Bro's public code.** Quickest start and already has a blocker, but its
  structure around tabs limits the gains.
- **C. New app on Firefox's engine.** Strongest blocking, but too heavy for 1.9 GB of memory.
