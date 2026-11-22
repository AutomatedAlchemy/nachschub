# App reference

How the app behaves, by area. Numbers in brackets are the app version that introduced a behaviour.

## Updates from the feed folder

The app can show an update banner for a newer APK that lies in the feed folder. Put the APK into `<feed>/app/`, for
example as `Nachschub-<versionName>.apk`, and write `<feed>/app/latest.json`:
`{"versionCode": 23, "versionName": "0.15.1", "apk": "Nachschub-0.15.1.apk"}`. Whatever syncs the folder carries
both to the phone. Copy the APK under a name that starts with a dot first and rename it, so the phone never sees half
a file.

- The app reads `app/latest.json` on every scan and every return to the app. When its `versionCode`
  is higher than the installed one and the APK named there exists, the banner shows.
- A tap opens `app/` in the system Files app. A tap on the APK there starts the installer, with the
  Files app as the source (Android may ask once to allow installs from it); "Update" installs over the
  old version and the log stays. ✕ hides the banner until the app process restarts.
- Nachschub holds no install permission (`REQUEST_INSTALL_PACKAGES`) and never starts the installer itself.
- Android only accepts an update signed with the same key, so an APK signed with another key cannot replace
  the app.
- The session row of the log carries the app version, so the exported log shows which build ran.

## Menu (0.11)

The icon at the top right of the feed opens the menu. It replaces the old stats screen. While it is open the
feed is paused and its position is kept; the open impression ends with exit `stats` as before. A bottom bar
switches between three destinations. Back goes from a sub page to its parent, and from a tab's first page to
the feed. Tapping a tab again returns to its first page.

**Library** (first page). Every item you have seen, voted on or commented on, read from the live event log
on the phone (not from `feedback.json`), so it is current. The header counts items, upvoted, downvoted and
total watch time.
- Filter: All, Upvoted, Downvoted, Not voted.
- Sort: Watch time, Views, Upvotes first, Downvotes first, Last seen, Last vote. A chip flips the direction
  (largest or newest first by default). Filter, sort and direction are kept across restarts.
- Each row shows a thumbnail, the caption, watch time, views and the vote. The caption is the manifest
  `caption`; a card shows its front; otherwise the file name.
- Thumbnails: images and GIFs are decoded as one still frame by a Coil loader that has no GIF decoder, so a
  list never animates. A video shows a poster frame from `MediaMetadataRetriever`, made two at a time off the
  main thread and kept in a 16 MB LRU cache. A card is a text tile.
- Tap a row for the item page: a larger still, caption, manifest fields (purpose, format, template, source,
  tags), views, watch time, mean view time, last seen, the vote and when, your comments, quiz answers and the
  vote history from the log. The two arrows change the vote (no swipe on after a downvote). "Open in feed"
  closes the menu and moves the feed to the item. It is off when the item is not in the current order (expired
  or not in the folder any more).

**Analysis.** Reads `feedback.json` from the folder root. The app does not write this file: a job on another machine
makes it from the exported log (keys in [feedback-json.md](feedback-json.md)). The top card shows
when it was generated ("older than 2 days" past 48 h) and the data basis. Missing keys and schema 1 files
are accepted. Without the file the page says so. Sub pages:
- Overview: data basis, the observations (watched longer, watched shorter, liked), the votes conclusions or
  "too few votes yet".
- Topics (purpose, topic, blog), Production (source, format, media, sound), Colour (brightness,
  colourfulness, hue with a swatch): one row per value with n, median view time, a bar for the view time
  against the session norm (`exp(mean_residual)`, "x1.35 of usual view time", with a whisker of one standard
  error) and the up/down counts of voted items. Values with fewer first views than `min_n` are in a folded
  "too few" part.
- Votes: AUC bars with their intervals and a line at 0.5 (0.5 = no better than chance), the look-similarity
  test, the downvote rate per value, and the downvoted items. Before 10 downvotes it shows the too-few state.
- Most / least watched, Comments: the lists from `feedback.json`.
- Feed model: from `scores.jsonl` (the same file the shuffle uses), the header (`ver`, `eps`, `temp`,
  `clamp`) and the 15 highest and 15 lowest scores with captions and the weight factor `exp(score / temp)`.

**Settings.** Version, folder, number of items, time of the last export, and the actions Rescan, Export now
and Change folder.

Code: `MenuScreen.kt` (navigation, settings), `LibraryUi.kt`, `AnalysisUi.kt`, `Thumbs.kt`; pure logic with JVM
tests in `LibraryLogic.kt` (filter, sort, back stack, log details), `FeedbackReport.kt` (parser) and
`MiniJson.kt` (own JSON reader, because `org.json` is only a stub in JVM tests).

## Quiz cards (0.10)

Manifest lines with `kind: "card"` and the card in field `card` (format: [cards.md](cards.md)) are feed items without a file. The key is the manifest id.
They are shuffled like the other items (`published_at` and `expires_at` count). A card needs a text `front`, an
`input.widget` of radio, select, number or word, and an `answer`; one over 20000 characters or without these is skipped.

- The page is the offline card kit, `app/src/main/assets/lernkit/card.html` (one self-contained page), shown in a WebView. The app calls `LernKit.show(card, state)`. The kit does the grading and
  shows right or wrong, the correct answer and the explanation.
- The WebView loads only `file:///android_asset/lernkit/`: JavaScript on, no network (`blockNetworkLoads`), no
  file or content access, no geolocation, no storage; navigation and requests to anything else are refused. The app has
  no permissions. The page can call two methods on `GifScrollBridge`, `onAnswer` and `onState`; their text is capped
  at 8000 characters and checked against the card (option text, number, word letters) before it is used.
- The card's state is kept per card in the prefs `card-state` (the kit's state JSON) and given back to
  `LernKit.show` when the card opens again. After the answer the kit's answered state stays there, so a rebuilt page
  or a restart shows the result and the back again. An answered card cannot be answered a second time: the bridge
  logs no second `answer` row for it.
- Solved cards leave the feed (0.12.0, policy v7). A card with an `answer` row that has `correct` 1 never comes back
  in practice: it goes in a last tier after every other item, in shuffle and in newest first, so only a swipe
  through the whole feed reaches it. Library "Open in feed" still finds it and shows the result. A card solved
  during the session stays where it is until the next order is built.
- Failed cards come back empty (0.12.0). A card whose answers were all wrong has no waiting time: it is an ordinary
  item, and the usual weights (seen tier, `recencyFactor`) decide when it comes up. When an order is built the app
  clears the stored card state of every such card whose state says answered, so the next time it shows it is empty
  and can be answered again. Until then, scrolling back to a just-failed card shows its result. A half-played retry
  is not cleared. The retry writes a second `answer` row with `first` 0. Source of truth for solved and failed is the
  log's `answer` rows (append-only, exported), not the card-state pref, which is cleared and says nothing about
  right or wrong.
- Taps go to the card; there is no pause or double-tap layer. The vote group (up arrow, vote, down arrow) and the
  comment button (icon and count, as on the media rail) are in the header row, left of the reload icon. Comments on
  a card (0.12.0) use the card's manifest id as key and open the same text box; the card ignores the keyboard
  while the box is open and nothing pauses, as a card has no time line. A vertical drag on
  the card moves the feed (the app takes it before the WebView does); while the soft keyboard or the comment box is
  open the feed does not scroll.
- Log: `answer` rows, see "Event log v2".

## Sound

- Sidecar files: `ogg`, `opus`, `mp3`, `m4a`, `aac`, `wav`, `flac`, matched by extension. If one
  image has several, the first in that order wins. Sound files on their own are not feed items. A
  sound file next to a video is ignored: the video plays its own sound track.
- Playback starts when the page settles and stops when it leaves the screen, the app goes to the
  background or the menu opens. It uses `MediaPlayer` with media volume.
- While the sound plays it is the clock for the GIF: the frame shown is the one at the sound's
  position modulo the GIF loop, so a sound of one or more GIF loops stays in step, also after a pause
  or a seek. Make the sound exactly one loop long (or a whole number of loops for music). A sound shorter than the GIF cuts the GIF off at each
  sound loop. Animated WebP and GIFs the app's decoder cannot read go through Coil instead; they
  restart with each sound loop and have no hold or bar, since Coil cannot pause or seek them.
- Audio focus `GAIN_TRANSIENT_MAY_DUCK` is held only while a sound plays: other music gets quieter
  and comes back on the next silent item. A call stops the sound for the rest of that impression.

## Pause and progress bar

- GIFs play through the app's own decoder (`GifClip.kt`), because Android's AnimatedImageDrawable
  can neither resume after a stop nor seek. It composites frames like the browsers (canvas starts
  transparent, disposal 2 clears to transparent, disposal 3 restores) and counts delays under 20 ms
  as 100 ms, like Coil. Files over 64 MB or 4 megapixels go to Coil.
- Only the item on screen plays; the neighbours wait on their first frame. Leaving an item and
  coming back starts it from the beginning, like its sound.
- The time line of an item is its sound while the sound plays (length = sound length), otherwise
  one GIF loop. Muting switches to the GIF loop without a jump. An image without a GIF uses the
  sound's time line, so a voiced study card can be paused and replayed too.
- Tap: pauses after the double-tap timeout (about 0.3 s), so a double-tap only upvotes. A hold
  during a tap pause does nothing.
- Hold: pauses after the long-press time (about 0.4 s), so swipes and double-taps are not affected.
  Sound pauses too. Moving the finger while holding does not scroll; lift it first.
- Bar: tap to jump, or drag sideways (a vertical swipe on it still scrolls). While dragging,
  GIF and sound stand still and the position shows as seconds; on release both go on from there.

## Video

- Videos play through Android's own `MediaPlayer` into a `TextureView` (`VideoPlayer.kt`); no extra
  library. Which codecs play depends on the phone (H.264, H.265, VP9 and AV1 on most current ones).
- Only the video on screen plays, in a loop, from the start each time its page settles. The pages
  next to it, and the stats list, show its first frame (`MediaMetadataRetriever`). The screen stays
  on while a video is ready on screen (also while held), not on a video that failed.
- The time line is the video itself; muting only sets the volume to 0, so the picture plays on and
  the position stays. Audio focus is held only while a video with a sound track plays unmuted.
- Hold pauses picture and sound. Dragging along the bar shows the frame under the finger; it can
  lag behind on files with few keyframes (each seek decodes from the keyframe before it), most of
  all on slow phones. Encode feed videos with a keyframe every second or two (`ffmpeg … -g 30`).
- Tested on the emulator (software decoders) with H.264+AAC, H.264 without sound, H.264 with
  rotation metadata (shown upright), VP9+Opus WebM and a truncated MP4 (logged as `video error`).

