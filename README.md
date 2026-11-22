# Nachschub

Android app: scroll through a local folder of GIFs, images, videos and quiz cards like a short-video feed.
The app has no account, no network access and no permissions. It reads one folder you pick and logs how long
you look at each item and how you vote on it, so that you (or a script) can decide what goes into the folder next.

"Nachschub" is German for "fresh supply". What the feed shows is up to whatever fills the folder: a script, a
sync job, an AI agent, or you by hand.

## What it does

- Pick a folder once (system folder picker). Subfolders are included, hidden folders are skipped.
- Swipe up and down. The right rail has an up arrow, the item's vote (`1`, `0` or `-1`), a down arrow and a
  comment button. A double-tap is an upvote. A downvote swipes on to the next item.
- GIFs, images and videos (`mp4`, `m4v`, `mov`, `webm`, `mkv`, `3gp`). An image or GIF with a sound file of the
  same base name next to it (`x.gif` + `x.ogg`) plays that sound. Tap or hold to pause, drag the bar to seek.
- Quiz cards, word puzzles and four learn games (match, order, sort, fill the gaps) as feed items. The app grades
  them offline. Solved cards leave the feed, failed cards come back empty.
- Shuffle that prefers new and unseen items, or newest first. An optional score file lets a model weight items.
- A menu with a library of everything you have seen, an analysis view, and settings.
- An event log with one row per impression, vote, comment and answer. It is exported into the folder as
  `gifscroll-events.tsv`, so it travels with whatever syncs the folder.

## Install

Download the APK from the [releases](https://github.com/AutomatedAlchemy/nachschub/releases) page and open it on the phone (Android 9 or later). Android
asks once to allow installs from the app you opened it with.

Install updates over the old version. Uninstalling deletes the log inside the app; the exported copy in the
folder stays.

## Try it with the sample feed

1. Copy the folder [`sample-feed/`](sample-feed) to the phone, for example to `Documents/Feed`.
2. Open Nachschub and pick that folder.

The sample holds a few images, an animated GIF with sound, and one card of every kind, the four games included.
The buttons and messages of the card page are in German for now ("Antworten" is "Answer").
`python3 tools/make_sample_feed.py <folder>` writes the same feed again (needs Pillow).

## Fill your own feed

Put media files into the folder. Add a `manifest.jsonl` in the folder root to give items an id, a caption, a
publishing time or an expiry, and to add cards:

    {"id": "pic-0001", "file": "pics/0001.png", "caption": "First item", "published_at": "2026-01-05T07:00:00+01:00"}
    {"id": "card-0001", "kind": "card", "card": {"id": "c1", "front": "2 + 2 = ?", "input": {"widget": "number"}, "answer": 4, "back": "Four."}}

`python3 tools/check_feed.py <folder>` checks a folder against the rules the app applies.

Any tool that syncs a folder to the phone works for delivery, for example Syncthing.

- [docs/feed-format.md](docs/feed-format.md): manifest fields, expiry, how shuffle picks, score file
- [docs/cards.md](docs/cards.md): quiz cards, word puzzles and games
- [docs/event-log.md](docs/event-log.md): the log the app writes
- [docs/feedback-json.md](docs/feedback-json.md): the optional analysis file the menu shows
- [docs/app.md](docs/app.md): menu, sound, pause, video and updates in detail

## Build

Needs JDK 17 or later and the Android SDK (platform 35).

    ./gradlew assembleDebug testDebugUnitTest

The APK is `app/build/outputs/apk/debug/app-debug.apk`. For a signed release build, copy
`keystore.properties.example` to `keystore.properties`, fill in your keystore, and run `./gradlew assembleRelease`.

## License

MIT, see [LICENSE](LICENSE). The card page `app/src/main/assets/lernkit/card.html` bundles
[KaTeX](https://katex.org) and [markdown-it](https://github.com/markdown-it/markdown-it) (both MIT) and
[Svelte](https://svelte.dev) runtime code (MIT).
