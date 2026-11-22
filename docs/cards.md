# Cards: quiz, word puzzle, games

A card is a manifest line without a media file: `kind: "card"` and the card itself in the field `card`.

    {"id": "card-geo-0001", "kind": "card", "purpose": "quiz", "caption": "Capital of Australia?",
     "published_at": "2026-01-05T07:00:00+01:00",
     "card": {"id": "geo-1", "front": "What is the capital of Australia?",
              "input": {"widget": "radio", "options": ["Sydney", "Canberra", "Melbourne"]},
              "answer": "Canberra", "back": "Canberra was built as the capital, between Sydney and Melbourne."}}

The manifest `id` is the item's key in the feed and in the log. `card.id` is the card's own id; `answer` rows of the
event log carry it. `published_at` and `expires_at` work as for media items.

`python3 tools/check_feed.py <folder>` checks every card against the rules below.

## Card fields

| Field | Rule |
|---|---|
| `id` | 1 to 80 characters of `A-Z a-z 0-9 _ . -` |
| `front` | The question. Markdown and KaTeX (`$...$`). Up to 600 characters; about 300 fit a phone screen without scrolling |
| `back` | The explanation shown after the answer. Up to 4000 characters |
| `input.widget` | `radio`, `select`, `number`, `word` or `game` |
| `answer` | Depends on the widget, see below |

The app skips a card whose JSON is over 20000 characters.

## Widgets

**`radio` and `select`.** `input.options` is a list of 2 to 12 different texts, each up to 300 characters. `answer` is
the exact text of the right option, or a list of option texts when several count as right.

**`number`.** `answer` is a number, or a list of numbers that all count as right. The user may type a comma or a point.

    {"id": "m-1", "front": "$7 \\cdot 8 = {?}$", "input": {"widget": "number"}, "answer": 56, "back": "56."}

**`word`.** A word puzzle: the user guesses the word in several tries and sees per letter whether it is right, in the
word, or absent. `front` is the hint and must not contain the word. `answer` is the word: 3 to 12 letters of A-Z, Ä, Ö,
Ü, upper case. `input.tries` is the number of tries, 1 to 10, default 6. There is no dictionary: any letter sequence of
the right length counts as a try.

    {"id": "w-1", "front": "Frozen water. 3 letters.", "input": {"widget": "word", "tries": 6}, "answer": "ICE", "back": "Ice."}

**`game`.** `input` is `{"widget": "game", "engine": ..., "template": ..., "params": {...}}`. `template` names an entry of
`tools/games/templates.json`; use the engine's name. Every engine takes an optional `params.timer_s` (10 to 600
seconds). Texts are 1 to 300 characters and must differ within a list. Answers are lists of indices, counted from 0.

| Engine | `params` | `answer` |
|---|---|---|
| `match` | `left` and `right`: two lists of the same length, 3 to 6 texts | for each `left` entry the index of its `right` partner; no index twice |
| `order` | `items`: 3 to 8 texts, stored in a mixed order | the indices of `items` in the right order |
| `sort` | `items`: 4 to 8 texts; `bins`: 2 to 4 texts | for each item the index of its bin |
| `cloze` | `text` with 1 to 4 gaps written `___`; `chips`: 2 to 7 texts, at least one per gap | for each gap the index of its chip |

    {"id": "g-1", "front": "Match each planet to its place from the sun.", "back": "Mercury, Venus, Earth, Mars.",
     "input": {"widget": "game", "engine": "match", "template": "match",
               "params": {"left": ["Earth", "Mars", "Venus"], "right": ["second", "third", "fourth"], "timer_s": 90}},
     "answer": [1, 2, 0]}

Keep game texts short: two-line items in a sort with 4 bins and 8 items scroll on a small phone.

## What the app does with an answer

- The card page grades the answer and shows right or wrong, the correct answer and `back`. The app checks the page's
  result against the card again before it logs it.
- One `answer` row per answered card goes into the event log ([event-log.md](event-log.md)).
- A solved card leaves the feed. A failed card comes back empty later and can be answered again.
- A solved card counts as half an upvote for readers of the log, unless the card has a tapped vote.

## Extra fields

A card may carry more fields; the app ignores what it does not know. The study tool
[study](https://github.com/AutomatedAlchemy/study) writes cards with `muster`, `thema` and `hinweis`
(an error pattern number, a topic code, and whether the front hints at the answer); its contract is in that repo's
`docs/feed_lernkarten.md`. `muster` must be a whole number or null, `hinweis` true or false.
