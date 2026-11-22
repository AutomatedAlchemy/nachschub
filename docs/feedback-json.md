# feedback.json, schema 2

The Analysis pages of the menu read `feedback.json` from the root of the feed folder. The app never writes it: a job
outside the app computes it from the exported event log ([event-log.md](event-log.md)) and the manifest. Samples of
both vote states are in `app/src/test/resources/` (`feedback_sample.json` is full, `feedback_too_few.json` has too
few votes). A key may be added in a later schema; a key is not removed or retyped within schema 2.

Top level:

| key | type | meaning |
|---|---|---|
| `schema` | int | 2. Raised when a key is removed or changes its meaning |
| `generated` | string | UTC time of the run, `YYYY-MM-DDTHH:MM:SSZ` |
| `basis` | object | Data basis, see below |
| `label` | string | One sentence on how the dwell residual is made |
| `votes` | object | Votes section, see "votes" below |
| `min_n` | int | 8: a group value needs this many labelled first views to be in `groups` |
| `groups` | object | `{dimension: [row]}`, rows sorted by `mean_residual` (highest first) |
| `too_few` | object | `{dimension: [{value, n, comments}]}` for values under `min_n` |
| `top`, `bottom` | array | The 10 first views with the highest and lowest residual: `{id, template, caption, residual, dwell_s}` |
| `comments` | array | Newest first, at most 60: `{time, item, caption, text}` (`time` is local time `YYYY-MM-DD HH:MM`; `item` can be null) |
| `observations` | object | `{more, less, liked}`: arrays of plain sentences |

`basis`: `date_from`, `date_to` (string or null), `days`, `sessions`, `impressions`, `first_views`, `labelled` (ints),
`likes` and `liked_items` (items with a tapped upvote, legacy likes included; same number), `downvotes` (items whose
last tapped vote is down), `like_rate` (float, upvoted share of the labelled items), `comments` (int, all comments),
`largest_session_share` (float), `skipped_rows` (`{row type: count}`), `caveat` (string or null, set when the data is thin).

`groups` and `too_few` dimensions: `purpose`, `source`, `media`, `sound`, `topic`, `format`, `blog`. Three more,
`brightness` (`dark` below 0.35, `light` from 0.65, else `mid`, on the mean luma), `colourfulness` (`low`, `mid`, `high`
by terciles over all cached items) and `hue` (`red`, `orange`, `yellow`, `green`, `cyan`, `blue`, `purple`, `pink`, or
`grey` when the coloured share is under 0.1), are optional: they exist only when the writer has colour features of
the items. Cards have no colour and are left out of them.

A group row:

| key | type | meaning |
|---|---|---|
| `value` | string | The group value |
| `n` | int | Labelled first views of this value |
| `median_dwell_s` | float | Median dwell in seconds, comment time taken off |
| `mean_residual` | float | Mean log-dwell residual (0 = session norm) |
| `se` | float or null | Standard error of the mean residual (null for n = 1) |
| `like_rate`, `back_rate` | float | Share of the n items that are upvoted, or that the reader swiped back to |
| `likes` | int | Upvoted items among the n (legacy likes included) |
| `comments` | int | Comments on items of this value |
| `voted_n` | int | Items of this value shown in sessions with app 0.11.0 or later (all of them, not only the n labelled ones) |
| `up`, `down` | int | Tapped upvotes (legacy likes not counted) and downvotes among those `voted_n` items |
| `quiz_half` | int | Solved cards without a vote row among them (half vote) |

`voted_n` is 0 (and so are the other three) while there are no voting sessions.

`votes` always has: `state` (`"too_few"` or `"analysis"`), `voting_sessions`, `items` (the comparison group: items shown in
voting sessions), `down`, `up` (tapped, legacy not counted), `legacy_up` (legacy likes among these items),
`legacy_up_all` (in the whole log), `quiz_half`, `min_down` (10) and `downvoted`: up to 20 of `{id, caption, format,
template}`. That is the whole object in the `too_few` state (fewer than `min_down` downvotes).

With `state` = `"analysis"` it has these keys in addition:

| key | type | meaning |
|---|---|---|
| `base_rate` | float | Share of `items` that are downvoted |
| `compare` | object | `{topic, production, colour, embedding}`, each a feature group scored by the AUC of out-of-fold ridge predictions of "was downvoted" |
| `best` | string or null | The group with the highest AUC |
| `neighbours` | object | `{vis, cap}`: null, or `{down_items, mean_cos_down, mean_cos_random, p}` (are downvoted items closer to each other in look or caption space than random items; p is a permutation p-value) |
| `rates` | object | `{dimension: [{value, n, down, up, quiz, rate}]}` for values with n >= 8, highest `rate` first. Dimensions: purpose, topic, blog, source, template, format, generator, media, sound. `quiz` = solved cards without a vote |
| `colour_rates` | array | `{value, n, down, rate}` for `dark`, `light` and `hue <name>` (same groups as the colour pages: `dark`, `light`, hue groups with `hue grey` for low colour; n >= 8 for hues) |
| `conclusions` | array | Plain sentences, the last one is always "one person, a hint, not a rule" |

A `compare` entry has `auc`, `lo`, `hi` (90 % bootstrap interval), `coverage` (share of items with data for this group)
and `columns`. `lo_adj` (98.75 % lower bound, adjusted for picking the best of four) is present when `auc` is. Every group except `best` also has `behind_best` (AUC distance to the best) and `behind_lo`
(5 % bound of that distance). A group without any data has `auc`, `lo`, `hi` = null, `coverage` 0.0 and `columns`.
AUC 0.50 is chance.
