# Feed folder format

## Content manifest

Generated content should come with `manifest.jsonl` in the folder root, one JSON object per line:

    {"id": "life-0001", "file": "gifs/0001_canteen.gif", "source": "own:canteen.gif", "template": "drake",
     "caption": "…", "tags": ["campus", "canteen"], "created_at": "2026-11-06T19:00:00+01:00",
     "variant_of": null, "generator": "my-script"}

`id` and `file` (path relative to the folder) are required; a card line has `kind: "card"` and `card` instead of
`file` ([cards.md](cards.md)). Files without a manifest line are shown too, without caption or id. The app logs `id`
as the item id; training joins the other fields from the manifest. Optional fields the app shows or a reader can use:

- `source` (`tenor:<id>`, `own:<path>` or `generated:<format>`) and `format` (a fixed vocabulary:
  `tenor-caption`, `drake`, `chart`, `flashcard`, …); the generating agent's own wording is kept
  in `source_detail` / `template_detail`.
- `purpose`: `fun`, `learn` (study items), `news` or `quiz` (cards). Learn items also carry
  `text` (every text on the image, in reading order) and `facts` (each claim with its source).
- `audio`, `audio_kind` (`sfx` or `music`), `audio_desc`, `audio_ms` for items with a sound. The
  app finds sounds by file name, not through the manifest.

- `published_at` (0.6): ISO 8601 with offset, e.g. `2026-11-07T07:35:05+01:00`. A date without time
  means 00:00 of that day in the device's zone. Gives the item a higher picking weight while new.
- `expires_at` (0.6): same formats; a date without time means the end of that day. No value means
  never. Values that cannot be parsed count as absent.

Items made from blog posts also carry `blog`, `post`, `lang`, `source_url`, `text` and `facts`; the
app ignores them.

### Expiry and newer-first picking (0.6)

- Items whose `expires_at` is in the past are not shown, in shuffle and in newest first. The check
  runs when the order is built (app start, rescan, toggling shuffle), not while an item is on screen.
  The file stays in the folder; removing old files is the job of whatever writes the folder.
- Items with `published_at` get the weight `w = 1 + 9 * 0.5^(age_hours / 24)`: 10 when just
  published, 5.5 after a day, about 1 after a few weeks. With about 300 items a fresh one lands
  around position 27 on average, a normal one around 150. Future dates count as age 0. Items without
  `published_at` have `w = 1`.
- Shuffle orders by weighted random sampling without replacement (key `u^(1/w)`, highest first),
  the same order for the same seed. The logged `prob` of the item at rank r is
  `w_r / (sum of the weights of the items at ranks >= r)`.

### Learned scores (0.7, optional)

If the folder root holds `scores.jsonl`, shuffle uses it. Without the file nothing changes (`shuffle:v2`).

    {"ver": "m1", "eps": 0.1, "temp": 1.0, "clamp": 2.0}
    {"id": "life-0001", "score": 0.8}

- The first line is the header: `ver` (string, logged in the policy), `eps` (0 to 1), `temp` (above 0),
  `clamp` (0 or more). `temp` must be at least 1e-6 and `clamp / temp` at most 300, so no weight
  underflows to 0 even with `eps` 0. A missing or broken header, or values outside these limits, disables the whole file. Every other line is
  `{"id", "score"}`, matched to the manifest `id`; broken lines and ids that match no item are skipped.
  Items without a line, or without a manifest id, score 0.
- With `age_i` the weight from `published_at` above and `n` the number of live items:
  `w_i = age_i * exp(clamp(score_i, -clamp, +clamp) / temp)`, then `w'_i = (1 - eps) * w_i / W + eps / n`
  with `W` the sum of the `w_i`. The `w'_i` sum to 1 and every item keeps at least `eps / n`, so the model
  never stops seeing items it scores low.
- The order is drawn from `w'` with the same weighted sampling as v2, so the logged `prob`
  (`w'_r` over the sum of the `w'` at ranks >= r) is exact. Policy string `shuffle:v3:<seed>:<ver>`.
- The file is read on every scan (app start, Rescan). The menu sorting and `newest` ignore it.

### Seen items go to the back (0.8)

Items the log has an impression for come after all items it has none for.

- Seen state is a snapshot of the log (last time each item left the screen), taken when an order is
  built: app start, rescan after 30 minutes away, shuffle switched on. The order then stays fixed until
  the next of those events. Items viewed meanwhile do not move; they count as seen from the next order on.
- Unseen items come first, drawn by the weighted sampling above (age weight, or the scores' `w'`).
  Then come the seen items, drawn the same way with the weight `w * f`, where
  `f = 1 - 0.9 * 0.5^(hours_since_last_seen / 24)`: 0.1 right after viewing, 0.55 after a day, 0.775
  after two days, 0.99 after a week. A last-seen time in the future counts as 0 hours.
- The logged `prob` of the item at rank r is `w_r / (sum of the weights at ranks >= r in the same tier)`.
  This is exact because every unseen item sits before every seen one. Policy string `shuffle:v4:<seed>`,
  with a score file `shuffle:v4:<seed>:<ver>`. With no seen items the order equals v2 / v3.
- An item counts as seen when it has at least one `imp` row, however short. Votes alone do not count.
- Policy v6 (0.11.0): v5, with every item whose current vote is -1 having its weight multiplied by
  `DOWNVOTE_FACTOR` = 0.05 (after the seen factor, before the keys are drawn and before `prob` is computed, so
  `prob` stays exact). The vote is part of the snapshot taken when the order is built, like the seen state:
  a downvote during the session does not reorder the feed. The item stays in the pool and comes back rarely.
  Items with vote 0 or +1 are unchanged in the app; a score file can handle similarity to voted items.
  Policy string `shuffle:v6:<seed>`, with a score file `shuffle:v6:<seed>:<ver>`. With no downvoted items the
  order equals v5 for the same seed.
- Policy v7 (0.12.0): v6, then every solved card (the log has an `answer` row with `correct` 1 for it) goes in a third
  tier after the seen items. Its weight and its random key are drawn as before, so for the other items nothing
  changes; its `prob` is taken within the solved tier. The solved set is a snapshot taken with the seen state, when
  the order is built (start, rescan, toggling shuffle either way). In newest first the solved cards come last, newest
  first among themselves. `spaceCards` leaves the solved cards out of the spacing and appends them in order, so the
  spacing cannot pull one forward. With no solved cards the order equals v6 for the same seed. Policy string
  `shuffle:v7:<seed>`, with a score file `shuffle:v7:<seed>:<ver>`.
- Policy v5 (0.10.2): then the quiz and word cards are spaced out, so at least 7 other items lie between
  two cards (`FeedOrder.spaceCards`, `CARD_GAP`). A card that comes too early waits for the next allowed
  place, in drawn order; other items keep their order. Each item keeps the prob of its draw, so for a
  moved card `prob` is the chance of the draw, not of the shown rank. Without the spacing a batch of new
  cards would fill the top of the feed, because unseen items come first.

