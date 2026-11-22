#!/usr/bin/env python3
"""Check a Nachschub feed folder: manifest.jsonl, the files it names, cards, scores.jsonl.

    python3 tools/check_feed.py <feed folder>

Prints one line per problem and exits 1 if there is any. Standard library only.
"""
import datetime
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import cardlib  # noqa: E402

MEDIA = {'gif', 'png', 'jpg', 'jpeg', 'webp', 'bmp', 'heic', 'avif', 'mp4', 'm4v', 'mov', 'webm', 'mkv', '3gp'}
APP_CARD_JSON_MAX = 20000


def parse_time(value):
    """True if the app can read the value: ISO 8601 with or without offset, or a date."""
    if not isinstance(value, str):
        return False
    try:
        datetime.datetime.fromisoformat(value.replace('Z', '+00:00'))
        return True
    except ValueError:
        return False


def check_manifest(feed):
    problems, ids = [], set()
    path = os.path.join(feed, 'manifest.jsonl')
    if not os.path.isfile(path):
        return ['manifest.jsonl is missing (the app still shows the files, without captions and ids)'], ids
    with open(path, encoding='utf-8') as fh:
        for no, line in enumerate(fh, 1):
            if not line.strip():
                continue
            where = f'manifest.jsonl line {no}'
            try:
                item = json.loads(line)
            except ValueError as exc:
                problems.append(f'{where}: not JSON ({exc})')
                continue
            if not isinstance(item, dict):
                problems.append(f'{where}: not an object')
                continue
            iid = item.get('id')
            if not isinstance(iid, str) or not iid:
                problems.append(f'{where}: id missing')
            elif iid in ids:
                problems.append(f'{where}: id {iid!r} is used twice')
            else:
                ids.add(iid)
            for key in ('published_at', 'expires_at'):
                if item.get(key) is not None and not parse_time(item[key]):
                    problems.append(f'{where}: {key} {item[key]!r} is not ISO 8601')
            if item.get('kind') == 'card':
                card = item.get('card')
                problems += [f'{where}: card: {p}' for p in cardlib.validate_card(card)]
                if isinstance(card, dict) and len(json.dumps(card, ensure_ascii=False)) > APP_CARD_JSON_MAX:
                    problems.append(f'{where}: card JSON is over {APP_CARD_JSON_MAX} characters, the app skips it')
                continue
            rel = item.get('file')
            if not isinstance(rel, str) or not rel:
                problems.append(f'{where}: file missing (and kind is not "card")')
                continue
            if os.path.isabs(rel) or '..' in rel.split('/'):
                problems.append(f'{where}: file {rel!r} must be a path inside the folder')
            elif not os.path.isfile(os.path.join(feed, rel)):
                problems.append(f'{where}: file {rel!r} does not exist')
            elif rel.rsplit('.', 1)[-1].lower() not in MEDIA:
                problems.append(f'{where}: file {rel!r} has no media extension the app knows')
    return problems, ids


def check_scores(feed, ids):
    path = os.path.join(feed, 'scores.jsonl')
    if not os.path.isfile(path):
        return []
    with open(path, encoding='utf-8') as fh:
        lines = [ln for ln in fh if ln.strip()]
    if not lines:
        return ['scores.jsonl is empty']
    try:
        head = json.loads(lines[0])
        ok = (isinstance(head.get('ver'), str) and 0 <= head['eps'] <= 1 and head['temp'] >= 1e-6
              and head['clamp'] >= 0 and head['clamp'] / head['temp'] <= 300)
    except (ValueError, KeyError, TypeError, AttributeError):
        ok = False
    problems = [] if ok else ['scores.jsonl: header line is broken or out of range, the app ignores the whole file']
    for no, line in enumerate(lines[1:], 2):
        try:
            row = json.loads(line)
            if not isinstance(row['score'], (int, float)) or isinstance(row['score'], bool):
                raise ValueError
            if row['id'] not in ids:
                problems.append(f'scores.jsonl line {no}: id {row["id"]!r} is not in the manifest')
        except (ValueError, KeyError, TypeError):
            problems.append(f'scores.jsonl line {no}: not {{"id", "score"}}')
    return problems


def main(argv):
    if len(argv) != 2 or not os.path.isdir(argv[1]):
        print(__doc__.strip(), file=sys.stderr)
        return 2
    problems, ids = check_manifest(argv[1])
    problems += check_scores(argv[1], ids)
    for p in problems:
        print(p)
    print(f'{len(ids)} manifest items, {len(problems)} problems')
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
