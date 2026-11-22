# Event log v2

The app keeps the log in its private storage (`files/events-v2.tsv`, append-only) and writes a copy into the feed
folder as `gifscroll-events.tsv` on leaving the app and on Export (the file names keep the app's first name).
The app keeps the log in its private storage (`files/events-v2.tsv`, append-only) and writes a copy into the feed
folder as `gifscroll-events.tsv` on leaving the app and on Export (the file names keep the app's first name).
The log is meant for training a model that picks the next item. One row per impression, not
totals. Tab-separated, first line `#gifscroll-events v2`, the file path is always the last field:

    session  <session id>  <start epoch ms>  <utc offset min>  <app version>
    imp      <impression id>  <session id>  <pos>  <start epoch ms>  <dwell ms>  <exit>  <policy>  <rank>  <prob>  <fingerprint>  <item id>  <path>
    vote     <epoch ms>  <impression id>  <value: 1, 0 or -1>  <path>
    like     <epoch ms>  <impression id>  <path>     (before 0.11 only)
    unlike   <epoch ms>  <impression id>  <path>     (before 0.11 only)
    snd      <epoch ms>  <impression id>  <state>  <sound fingerprint>  <path>
    pause    <start epoch ms>  <impression id>  <held ms>  <position ms>  <length ms>  <hold|tap>  <path>
    seek     <epoch ms>  <impression id>  <from ms>  <to ms>  <length ms>  <path>
    video    <epoch ms>  <impression id>  <state>  <path>
    comment  <epoch ms>  <impression id>  <open ms>  <text>  <path>
    answer   <epoch ms>  <impression id>  <card id>  <value JSON>  <correct 0/1>  <first 0/1>  <tries>  <item id>

- An impression starts when a page settles on screen while the app is in front and the stats
  screen is closed. Every impression is logged, also fast skips of a few ms.
- `exit`: `next` (swiped on), `back` (swiped to the previous item), `background` (left the app),
  `stats` (opened the menu), `reorder` (shuffle toggled or rescan), `downvote` (0.11: the swipe
  to the next item that follows a downvote of this item). After a reorder the feed starts at rank 0 of
  the new order. A `downvote` dwell was cut short by the swipe, so readers should not use it as a dwell
  label. The vote still counts.
- A pause over 10 minutes starts a new session; `pos` counts impressions within the session.
- `policy` is what ordered the feed: `shuffle:v7:<seed>`, `shuffle:v7:<seed>:<ver>` (0.12.0: v6 with solved cards
  in a last tier, see "Seen items go to the back"), `shuffle:v6:<seed>`, `shuffle:v6:<seed>:<ver>` (with a score file, see
  "Learned scores"; v6 since 0.11.0 is v5 with downvoted items at weight x0.05, see "Seen items go to the back";
  `shuffle:v5:<seed>` and `shuffle:v5:<seed>:<ver>`: v5 since 0.10.2 is v4 with spaced cards; v4 since 0.8, see "Seen items go to the back"), `shuffle:v2:<seed>` and `shuffle:v3:<seed>:<ver>`
  (0.6 and 0.7, same formulas without the seen rule) or `newest`. `rank` is the item's index in
  that order, `prob` the chance the policy put it there. For `shuffle:v2` that is
  `w_r / (sum of the weights of the items at ranks >= r)` (v4: within the item's tier), computed once when the order is built
  (see "Expiry and newer-first picking"); for `newest` it is 1. Logs before 0.6 have policy
  `shuffle:<seed>` and logged 1/N, which was exact only at rank 0. Policy `jump` (0.11.1) marks the impression
  that starts after "Open in feed" from the menu: the user chose the item, it was not sampled, `prob` is 1.
  Models of first views and of position should skip these impressions. Keep
  some random picks once a model orders the feed, and log them, or the model only learns from
  its own choices.
- `fingerprint` is `<size>-<mtime ms>`. It changes when a file is replaced under the same name.
- `snd` rows (0.3) exist only for items with a sound. One at the start of each impression (`on` or
  `muted`), one per mute toggle, and one when playback fails: `error` (file unreadable or shorter
  than 100 ms), `nofocus` (another app holds audio focus, e.g. a call) or `lost` (focus taken away
  or headphones unplugged while playing). The sound fingerprint is the sidecar's
  `<size>-<mtime ms>`. Readers skip row types they do not know, so the header stays `v2`.
  Videos (0.5) with a sound track get `snd` rows too: the first one when the video is ready to play
  (a few hundred ms after the impression starts), not at the start; `error` does not occur for them
  (see `video`), and `nofocus`/`lost` mean the video went on without sound. Their sound fingerprint
  is the video's own.
- `vote` rows (0.11): the item's vote is now 1, 0 or -1 (key last, like every row). The app writes one row per
  change: up arrow, down arrow, double-tap (+1), and 0 when the active arrow is tapped again. The current vote
  of a file is the last of its `vote`, `like` and `unlike` rows in file order. A legacy `like` counts as +1 and
  an `unlike` as 0. A vote row is written only when the vote changes. A solved quiz or word card counts as +0.5
  in the readers (see `answer`); the app writes no vote row for it and the arrows show only what was tapped.
- `comment` rows (0.7): the comment button under the vote arrows opens a text field at the bottom (the
  keyboard's own microphone does voice input). While it is open the feed does not scroll, and an item
  that can pause (see "Pause and progress bar") stands still; that `pause` row says `comment` in the
  `hold|tap` column. `open ms` is how long the box was open. The text has tabs and line breaks turned
  into spaces, is trimmed and cut to 2000 characters. An empty text writes nothing, and closing the box
  (Back, a tap on the item, leaving the item) without sending writes no row. The count shows under the icon.
  Since 0.9.2 the unsent text stays as a draft for that item (app-private prefs `comment-drafts`, also across
  restarts) and is back when the box opens on the same item again; sending removes it. Drafts are not logged.
- `answer` rows (0.10): one per answered quiz or word card (see "Quiz cards"), always 9 fields, the manifest id of
  the card item in the last column. `card id` is `card.id` from the card, not the manifest id. `value JSON` is a JSON
  string for radio and select, a JSON number for number cards (what was typed, read with comma or point; the typed text
  as a JSON string if it is no number) and a JSON array of the upper-case attempts for word cards. `correct` is 1 for a
  right answer (word: solved). `first` is 1 when this log has no earlier `answer` row for the card id. `tries` is the
  number of attempts for word cards and empty for the others. The `imp` row of the card's impression is written when
  the card leaves the screen, like for every item.
  Readers count `correct` 1 as a vote of +0.5 for the card unless it has a `vote`, `like` or `unlike` row.
  Since 0.12.0 a card with a wrong answer comes back empty (see "Quiz cards"), so one card can have several `answer`
  rows: wrong, wrong, then right. Only the first has `first` 1. The app counts the card as solved once any row has
  `correct` 1.
- `comment` rows on a card (0.12.0) carry the card's manifest id as key, like the other rows of cards.
- `video` rows (0.5): `error` when a video cannot be played (unreadable file or codec). The page
  stays black; the impression is logged as usual, so drop it or treat it apart when training.
- `pause` rows (0.4): one per pause, written when it ends (or when the item leaves the screen
  during it). For a hold, `start epoch ms` is when the pause took effect, about 0.4 s after the
  finger came down (the long-press time), and `held ms` runs from then to the release. Since 0.6 a
  column before the path says `hold` or `tap`; a tap pause runs from the tap to the next tap or swipe.
  Rows from 0.4 and 0.5 have no such column and are all holds.
- `seek` rows (0.4): one per tap or drag on the progress bar, written when the finger leaves it;
  the epoch is that moment. A drag cut off because the item left the screen is not logged.
- Positions (`position`, `from`, `to`) are ms on the item's time line, `length ms` is that time
  line's length: the video's length for a video, the sound's length while the sound plays, else one
  GIF loop (see "Pause and progress bar"). Muting switches the time line within an impression, so compare a position with
  the length on its own row. Positions are accurate to about 0.1 s.
- `pause` and `seek` rows come before their impression's `imp` row, which is written when the
  impression ends; join them by impression id. The dwell time of the impression includes pauses.
- After a crash or power loss the file can hold NUL bytes in front of a row; readers strip them.
