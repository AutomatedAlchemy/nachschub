"""Rules for quiz cards, word puzzles and games in a Nachschub feed (docs/cards.md).

validate_card() returns a list of problems (empty = fine). Standard library only.
"""
import json
import os
import re
import unicodedata

WIDGETS = ('radio', 'select', 'number', 'word', 'game')
WORD_RE = re.compile(r'[A-ZÄÖÜ]{3,12}')
FRONT_MAX = 600  # the contract says "about 300"; this only stops runaway text
BACK_MAX = 4000
OPTION_MAX = 300
OPTIONS_MAX = 12
# The app drops a card whose JSON is over 20000 characters (MediaRepo.MAX_CARD_JSON, counted on org.json output,
# which escapes "/"). A margin below that keeps a card the checks accept from disappearing silently.
CARD_JSON_MAX = 18000
FILE_MAX = 1_000_000  # bytes of one card file, checked before json.load
KURS_RE = re.compile(r'[A-Za-z0-9_][A-Za-z0-9_.-]{0,39}')  # also a folder name and a file name: no '/', no leading '.'


# ---------- learn games (widget "game") ----------
# The card page (card.html) holds the same limits; a card outside them shows "Karte unbrauchbar".
GAME_ENGINES = ('match', 'order', 'sort', 'cloze')
GAME_STRING_MAX = 300
GAME_TIMER = (10, 600)
GAME_BRIEF_MAX = 300
GAP = '___'
TEMPLATE_RE = re.compile(r'[a-z0-9]+(\.[0-9]+)?')
TEMPLATES_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'games', 'templates.json')
GROWN_FILE = '~/.local/share/nachschub/games/templates_grown.json'
GROWN_ID_RE = re.compile(r'[a-z0-9]+\.[0-9]+')
# closed keys of params per engine and the length ranges of their lists
GAME_KEYS = {'match': {'left', 'right', 'timer_s'}, 'order': {'items', 'timer_s'}, 'sort': {'items', 'bins', 'timer_s'},
             'cloze': {'text', 'chips', 'timer_s'}}
_registry_cache = {}


def _read_templates(path):
    """{id: entry} of one registry file (cached by mtime); {} if the file is missing or unreadable."""
    try:
        st = os.stat(path)
        mtime = (st.st_mtime_ns, st.st_size)
        if _registry_cache.get(path, (None,))[0] != mtime:
            with open(path, encoding='utf-8') as fh:
                t = json.load(fh)['templates']
            _registry_cache[path] = (mtime, t if isinstance(t, dict) else {})
        return _registry_cache[path][1]
    except (OSError, ValueError, KeyError, TypeError):
        return {}


def grown_file():
    """Path of the grown registry (templates added on this machine); env NACHSCHUB_GAMES_GROWN overrides."""
    return os.path.expanduser(os.environ.get('NACHSCHUB_GAMES_GROWN') or GROWN_FILE)


def _grown_ok(tid, e, base):
    """A grown entry counts only if it is well formed and hangs on a base template of the same engine."""
    if not (isinstance(tid, str) and GROWN_ID_RE.fullmatch(tid) and isinstance(e, dict)):
        return False
    par = base.get(e.get('parent')) if isinstance(e.get('parent'), str) else None
    fixed, brief = e.get('fixed'), e.get('brief')
    return (e.get('engine') in GAME_ENGINES and isinstance(par, dict) and par.get('engine') == e['engine']
            and isinstance(fixed, dict) and set(fixed) <= {'timer_s'}
            and ('timer_s' not in fixed or (_int(fixed['timer_s']) and GAME_TIMER[0] <= fixed['timer_s'] <= GAME_TIMER[1]))
            and isinstance(brief, str) and 1 <= len(brief) <= GAME_BRIEF_MAX)


def load_templates(path=None):
    """{template id: entry}. With a path: that file only. Without: the static registry plus the valid entries of the grown
    registry (an id of the static file always wins, an invalid grown entry is ignored). {} for a missing or unreadable file."""
    if path:
        return _read_templates(path)
    base = _read_templates(TEMPLATES_FILE)
    out = dict(base)
    for tid, e in _read_templates(grown_file()).items():
        if tid not in base and _grown_ok(tid, e, base):
            out[tid] = e
    return out


def template_of(card):
    """The template of a card, derived at read time: input.template, else input.widget. No backfill of old cards."""
    inp = (card or {}).get('input') if isinstance(card, dict) else None
    if not isinstance(inp, dict):
        return None
    t = inp.get('template')
    return t if isinstance(t, str) and t else inp.get('widget')


def _int(x):
    return isinstance(x, int) and not isinstance(x, bool)


def _texts(lst, lo, hi, name, p):
    """Checks a list of 1..300 character texts, unique; returns the length or None after adding the problems to p."""
    if not isinstance(lst, list) or not (lo <= len(lst) <= hi):
        p.append(f'params.{name} must be a list of {lo} to {hi} texts')
        return None
    if not all(isinstance(x, str) and x.strip() for x in lst):
        p.append(f'params.{name} holds an empty or non-text entry')
        return None
    if any(len(x) > GAME_STRING_MAX for x in lst):
        p.append(f'params.{name} has an entry over {GAME_STRING_MAX} characters')
    if len({x.strip().casefold() for x in lst}) != len(lst):
        p.append(f'params.{name} contains duplicates')
    return len(lst)


def gap_count(text):
    """Number of "___" gaps in a cloze text; None if it holds a "____" run."""
    return None if '____' in text else text.count(GAP)


def _game_problems(inp, ans):
    p = []
    extra = set(inp) - {'widget', 'engine', 'template', 'params'}
    if extra:
        p.append(f'input.{sorted(extra)[0]} is not allowed for game')
    eng, tpl, par = inp.get('engine'), inp.get('template'), inp.get('params')
    if eng not in GAME_ENGINES:
        return p + [f'input.engine must be one of {"/".join(GAME_ENGINES)}']
    if not isinstance(tpl, str) or not TEMPLATE_RE.fullmatch(tpl):
        p.append('input.template missing or not like "match" or "match.2"')
    else:
        entry = load_templates().get(tpl)
        if entry is None:
            p.append(f'input.template {tpl!r} is not in the registry')
        elif entry.get('engine') != eng:
            p.append(f'input.template {tpl!r} belongs to another engine')
    if not isinstance(par, dict):
        return p + ['input.params missing']
    bad = set(par) - GAME_KEYS[eng]
    if bad:
        p.append(f'params.{sorted(bad)[0]} is not allowed for {eng}')
    t = par.get('timer_s')
    if t is not None and not (_int(t) and GAME_TIMER[0] <= t <= GAME_TIMER[1]):
        p.append(f'params.timer_s must be a whole number {GAME_TIMER[0]} to {GAME_TIMER[1]} or absent')
    n = rng = None  # n answers, each in 0..rng-1
    distinct = True
    if eng == 'match':
        n = _texts(par.get('left'), 3, 6, 'left', p)
        r = _texts(par.get('right'), 3, 6, 'right', p)
        if n is not None and r is not None:
            if n != r:
                p.append('params.left and params.right need the same length')
            rng = r
    elif eng == 'order':
        n = rng = _texts(par.get('items'), 3, 8, 'items', p)
    elif eng == 'sort':
        n = _texts(par.get('items'), 4, 8, 'items', p)
        rng = _texts(par.get('bins'), 2, 4, 'bins', p)
        distinct = False
    else:
        text = par.get('text')
        gaps = None
        if not isinstance(text, str) or not text.strip() or len(text) > GAME_STRING_MAX:
            p.append(f'params.text must be 1 to {GAME_STRING_MAX} characters')
        else:
            gaps = gap_count(text)
            if gaps is None or not 1 <= gaps <= 4:
                p.append('params.text needs 1 to 4 gaps "___" and no "____"')
                gaps = None
        chips = _texts(par.get('chips'), 2, 7, 'chips', p)
        if gaps is not None and chips is not None:
            if chips < gaps:
                p.append('params.chips has fewer entries than there are gaps')
            n, rng = gaps, chips
    if n is None or rng is None or p:
        return p
    if not isinstance(ans, list) or len(ans) != n or not all(_int(a) and 0 <= a < rng for a in ans):
        return p + [f'answer must be a list of {n} indices, each 0 to {rng - 1}']
    if distinct and len(set(ans)) != n:
        p.append('answer repeats an index')
    return p


def valid_kurs(k):
    return isinstance(k, str) and KURS_RE.fullmatch(k) is not None


def norm_word(s):
    return unicodedata.normalize('NFC', str(s)).upper()


def _num(x):
    return isinstance(x, (int, float)) and not isinstance(x, bool) and x == x and abs(x) != float('inf')


def validate_card(card):
    """Problems of one card (a dict of the cards[] list of a card file)."""
    if not isinstance(card, dict):
        return ['card is not an object']
    p = []
    cid = card.get('id')
    if not isinstance(cid, str) or not re.fullmatch(r'[A-Za-z0-9_.-]{1,80}', cid):
        p.append(f'id missing or not [A-Za-z0-9_.-]: {cid!r}')
    for k in ('front', 'back'):
        if not isinstance(card.get(k), str) or not card[k].strip():
            p.append(f'{k} missing or empty')
    if isinstance(card.get('front'), str) and len(card['front']) > FRONT_MAX:
        p.append(f'front longer than {FRONT_MAX} characters')
    if isinstance(card.get('back'), str) and len(card['back']) > BACK_MAX:
        p.append(f'back longer than {BACK_MAX} characters')
    if card.get('muster') is not None and not (isinstance(card['muster'], int) and not isinstance(card['muster'], bool)):
        p.append('muster is neither a number nor null')
    if 'hinweis' in card and not isinstance(card['hinweis'], bool):
        p.append('hinweis is not true/false')
    inp = card.get('input')
    if not isinstance(inp, dict) or inp.get('widget') not in WIDGETS:
        return p + [f'input.widget missing or not one of {"/".join(WIDGETS)}']
    w, ans = inp['widget'], card.get('answer')
    if 'answer' not in card:
        return p + ['answer missing']
    if w in ('radio', 'select'):
        opts = inp.get('options')
        if not isinstance(opts, list) or len(opts) < 2 or not all(isinstance(o, str) and o.strip() for o in opts):
            return p + ['options must be a list of at least 2 texts']
        if len(opts) > OPTIONS_MAX or any(len(o) > OPTION_MAX for o in opts):
            p.append(f'more than {OPTIONS_MAX} options or an option over {OPTION_MAX} characters')
        if len(set(opts)) != len(opts):
            p.append('options contain duplicates')
        answers = ans if isinstance(ans, list) else [ans]
        if not answers or not all(isinstance(a, str) and a in opts for a in answers):
            p.append('answer is not the exact text of an option')
    elif w == 'number':
        answers = ans if isinstance(ans, list) else [ans]
        if not answers or not all(_num(a) for a in answers):
            p.append('answer is not a number (or a list of numbers)')
    elif w == 'game':
        p += _game_problems(inp, ans)
    else:  # word
        for k in ('options', 'scale'):
            if k in inp:
                p.append(f'input.{k} is not allowed for word')
        tries = inp.get('tries', 6)
        if not (isinstance(tries, int) and not isinstance(tries, bool) and 1 <= tries <= 10):
            p.append('input.tries must be 1 to 10')
        if not isinstance(ans, str):
            p.append('word answer is not a text')
        else:
            if not WORD_RE.fullmatch(ans):
                p.append(f'word {ans!r}: need 3-12 letters A-Z Ä Ö Ü, upper case NFC')
            elif isinstance(card.get('front'), str) and ans in norm_word(card['front']):
                p.append('front contains the word')
    try:
        size = len(json.dumps(card, ensure_ascii=False, separators=(',', ':')))
    except (TypeError, ValueError):
        size = 0
    if size > CARD_JSON_MAX:
        p.append(f'card JSON is {size} characters, the app takes at most 20000 (checked at {CARD_JSON_MAX})')
    return p
