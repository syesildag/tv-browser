# Salon

A small web browser for watching videos on an Android TV. It is made for the remote control, blocks adverts, and keeps your favourite pages on the start screen.

It was built for a Xiaomi TV with Android 11 and an older, slower processor (32-bit ARM). It uses the web engine that is already on the TV, so the app itself is only about 4 MB.

## What it does

- **Bookmarks for any page**, shown as tiles with a picture. Hold OK on a tile to rename it, change its address, move it or delete it.
- **Built-in ad blocker**, using the engine of the Brave browser and three public lists: EasyList, EasyPrivacy and Liste FR.
- **Lists update by themselves once a day**, also when the app is closed. If a download is broken, the old lists stay in use.
- **Videos fill the screen by themselves**, and the arrow keys skip backwards and forwards.
- **Continue watching**: the last 12 unfinished videos, each at the place where you stopped.
- **Pop-ups**: adverts are blocked, and the app asks before another site opens.
- French or English, following the language of the TV.

## The remote

| Key | On a page | In a full screen video |
| --- | --- | --- |
| Arrows | Move the pointer; at the edge the page scrolls | Left and Right: skip 10 seconds, more when held. Up and Down: bring the pointer, for the site's own buttons |
| OK | Click | Pause or continue |
| Back | Previous page, then the start screen | Leave full screen |
| Menu, or hold Back | Open the bar: back, reload, start screen, address, save, ad blocker | |

Up at the top of a page also opens the bar. The number beside the shield is how many adverts were blocked. If a site does not work, select the shield to switch the blocker off for that site only.

## Build it

You need a Mac with the Android SDK (platform 37, build-tools 37.0.0, NDK 28.2.13676358), Java 25 and [Rust](https://rustup.rs) with the `armv7-linux-androideabi` target.

```sh
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
export JAVA_HOME=$(/usr/libexec/java_home -v 25)

tools/update-lists.sh      # download the ad lists that ship inside the app
tools/build-native.sh      # build the ad blocker engine
./gradlew assembleRelease  # app/build/outputs/apk/release/app-release.apk
```

The first two steps are needed once. Repeat the first to ship newer lists, and the second after a change in `native/`.

**The signing key is not in this project.** The build looks for `~/.salon-signing/key.properties`:

```properties
file=salon.p12
password=...
alias=salon
```

The key file lies in the same folder. Android only accepts an update signed with the same key, so keep a copy of that folder in a safe place. Without it, `assembleRelease` makes an unsigned app, and `assembleDebug` still works.

## Install it on the TV

Turn on USB debugging in the TV's developer options, then:

```sh
adb connect TV-ADDRESS:5555
adb install -r dist/salon-1.2.apk   # or the one you built
```

Turn USB debugging off again afterwards.

## Test it

```sh
./gradlew testDebugUnitTest lintDebug
node --test tools/bridge.test.mjs
node --test tools/scam.test.mjs     # needs Chrome; set CHROME to its program if it is somewhere else
cargo test --manifest-path native/Cargo.toml --release
```

Lint matters here: the unit tests run on the computer's Java and do not notice functions that Android 11 lacks.

For checks on the TV, `tools/testsite/serve.py` serves a page with a video, an embedded player, pop-ups and a test advert. Its first lines say how to use it.
It needs a test film, which is not in the project:

```sh
cd tools/testsite
ffmpeg -f lavfi -i testsrc2=size=1920x1080:rate=30 -f lavfi -i sine=frequency=440 -t 300 -c:v libx264 -preset veryfast -pix_fmt yuv420p -g 60 -c:a aac -movflags +faststart video.mp4
ffmpeg -i video.mp4 -frames:v 1 poster.jpg
```

## How it is made

| Folder | What is in it |
| --- | --- |
| `app/src/main/java/fr/salon/tv/blocker` | The ad blocker and its daily update |
| `app/src/main/java/fr/salon/tv/page` | The web page, the pointer and the bar |
| `app/src/main/java/fr/salon/tv/player` | The full screen video |
| `app/src/main/java/fr/salon/tv/home` | The start screen |
| `app/src/main/java/fr/salon/tv/store` | Bookmarks, positions and settings (SQLite) |
| `app/src/main/assets/bridge.js` | Runs in every page: finds the video and hides adverts |
| `native` | A thin layer around Brave's `adblock` engine, in Rust |
| `docs/superpowers` | The design and the plan |

## Limits

- One page at a time, and no downloads. That keeps memory use low.
- Adverts that a site puts inside its own video stream, as YouTube does, cannot be blocked reliably.
- Fake "confirm you're not a robot" layers with a QR code are removed by their looks. One that looks very different can still appear: never scan it.
- Sites with strong copy protection may refuse to play or stay in low quality.
- Only 32-bit ARM TVs are built. For another processor, add its target in `tools/build-native.sh` and `app/build.gradle.kts`.

## Licences

The code of Salon is under the [MIT licence](LICENSE).

The finished app also contains work by others, which keeps its own licence. The `adblock` engine is under the Mozilla Public License 2.0. EasyList, EasyPrivacy and Liste FR are made by the EasyList authors and offered under GPL 3 or CC BY-SA 3.0. The full notices are in the app, under Settings.
