#!/usr/bin/env python3
"""Write the sample feed: a few images, two GIFs (one with sound), cards of every kind, manifest.jsonl.

    python3 tools/make_sample_feed.py <folder>

Needs Pillow. The output is the same on every run.
"""
import json
import math
import os
import struct
import sys
import wave

from PIL import Image, ImageDraw, ImageFont

W, H = 720, 1280
BG, FG, DIM, ACCENT = (18, 20, 28), (240, 240, 245), (150, 155, 170), (255, 176, 59)
CREATED = '2026-01-01T08:00:00+00:00'


def font(size):
    try:
        return ImageFont.load_default(size=size)
    except TypeError:  # Pillow before 10.1
        return ImageFont.load_default()


def text_page(title, lines):
    img = Image.new('RGB', (W, H), BG)
    d = ImageDraw.Draw(img)
    d.text((60, 380), title, font=font(64), fill=ACCENT)
    y = 500
    for line in lines:
        d.text((60, y), line, font=font(36), fill=FG)
        y += 60
    d.text((60, H - 160), 'Nachschub sample feed', font=font(28), fill=DIM)
    return img


def bounce_frames(n=24):
    frames = []
    for i in range(n):
        t = i / n
        y = 980 - abs(math.sin(math.pi * t)) * 620
        img = Image.new('RGB', (W // 2, H // 2), BG)
        d = ImageDraw.Draw(img)
        d.line((0, 520, W // 2, 520), fill=DIM, width=4)
        d.ellipse((150, y / 2 - 30, 210, y / 2 + 30), fill=ACCENT)
        frames.append(img)
    return frames


def spinner_frames(n=20):
    frames = []
    for i in range(n):
        img = Image.new('RGB', (W // 2, H // 2), BG)
        d = ImageDraw.Draw(img)
        for k in range(12):
            a = 2 * math.pi * (k / 12)
            shade = int(60 + 180 * (((k - i * 12 / n) % 12) / 12))
            x, y = 180 + 90 * math.cos(a), 320 + 90 * math.sin(a)
            d.ellipse((x - 14, y - 14, x + 14, y + 14), fill=(shade, shade, shade))
        frames.append(img)
    return frames


def save_gif(frames, path, ms):
    frames[0].save(path, save_all=True, append_images=frames[1:], duration=ms, loop=0, disposal=1)


def save_beep(path, total_ms, rate=22050):
    """One short tick at the start, then silence: exactly one GIF loop long."""
    n = rate * total_ms // 1000
    data = bytearray()
    for i in range(n):
        t = i / rate
        amp = math.exp(-t * 40) * 0.6 if t < 0.15 else 0.0
        data += struct.pack('<h', int(32767 * amp * math.sin(2 * math.pi * 660 * t)))
    with wave.open(path, 'wb') as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(bytes(data))


CARDS = [
    ('quiz', {'id': 'sample-radio', 'front': 'What is the capital of Australia?',
              'input': {'widget': 'radio', 'options': ['Sydney', 'Canberra', 'Melbourne']}, 'answer': 'Canberra',
              'back': 'Canberra was built as the capital, between Sydney and Melbourne.'}),
    ('quiz', {'id': 'sample-select', 'front': 'Which of these is a prime number?',
              'input': {'widget': 'select', 'options': ['21', '27', '29', '33']}, 'answer': '29',
              'back': '29 has no divisor except 1 and itself. $21 = 3 \\cdot 7$, $27 = 3^3$, $33 = 3 \\cdot 11$.'}),
    ('quiz', {'id': 'sample-number', 'front': 'A right triangle has legs 3 and 4. How long is the hypotenuse?',
              'input': {'widget': 'number'}, 'answer': 5, 'back': '$\\sqrt{3^2 + 4^2} = \\sqrt{25} = 5$.'}),
    ('fun', {'id': 'sample-word', 'front': 'Frozen water. 3 letters.', 'input': {'widget': 'word', 'tries': 6},
             'answer': 'ICE', 'back': 'Water freezes to ice at 0 °C.'}),
    ('quiz', {'id': 'sample-match', 'front': 'Match each planet to its place from the sun.',
              'input': {'widget': 'game', 'engine': 'match', 'template': 'match',
                        'params': {'left': ['Earth', 'Mars', 'Venus'], 'right': ['second', 'third', 'fourth'],
                                   'timer_s': 90}},
              'answer': [1, 2, 0], 'back': 'Mercury, Venus, Earth, Mars.'}),
    ('quiz', {'id': 'sample-order', 'front': 'Put these in order, smallest first.',
              'input': {'widget': 'game', 'engine': 'order', 'template': 'order',
                        'params': {'items': ['kilometre', 'millimetre', 'metre', 'centimetre']}},
              'answer': [1, 3, 2, 0], 'back': 'Millimetre, centimetre, metre, kilometre.'}),
    ('quiz', {'id': 'sample-sort', 'front': 'Sort each animal into its group.',
              'input': {'widget': 'game', 'engine': 'sort', 'template': 'sort',
                        'params': {'items': ['eagle', 'salmon', 'sparrow', 'shark'], 'bins': ['bird', 'fish']}},
              'answer': [0, 1, 0, 1], 'back': 'Eagle and sparrow are birds, salmon and shark are fish.'}),
    ('quiz', {'id': 'sample-cloze', 'front': 'Fill the gaps.',
              'input': {'widget': 'game', 'engine': 'cloze', 'template': 'cloze',
                        'params': {'text': 'Water is made of ___ and ___.',
                                   'chips': ['hydrogen', 'oxygen', 'nitrogen', 'carbon']}},
              'answer': [0, 1], 'back': 'A water molecule is H2O: two hydrogen atoms and one oxygen atom.'}),
]


def main(argv):
    if len(argv) != 2:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    out = argv[1]
    os.makedirs(os.path.join(out, 'pics'), exist_ok=True)
    os.makedirs(os.path.join(out, 'gifs'), exist_ok=True)
    items = []

    def media(iid, rel, caption, **extra):
        items.append({'id': iid, 'file': rel, 'caption': caption, 'purpose': 'fun', 'created_at': CREATED, **extra})

    text_page('Swipe up', ['Each file in the folder is one item.', 'Swipe up for the next one,',
                           'down for the one before.']).save(os.path.join(out, 'pics/01_swipe.png'))
    media('sample-swipe', 'pics/01_swipe.png', 'Swipe up for the next item')
    text_page('Vote', ['Double-tap or the up arrow: upvote.', 'Down arrow: downvote and move on.',
                       'The button below takes a comment.']).save(os.path.join(out, 'pics/02_vote.png'))
    media('sample-vote', 'pics/02_vote.png', 'Votes and comments go into the log')
    text_page('Your feed', ['Put your own files into the folder', 'and describe them in manifest.jsonl.',
                            'See docs/feed-format.md.']).save(os.path.join(out, 'pics/03_yours.png'))
    media('sample-yours', 'pics/03_yours.png', 'Fill the folder with your own items')
    save_gif(bounce_frames(), os.path.join(out, 'gifs/04_bounce.gif'), 40)
    save_beep(os.path.join(out, 'gifs/04_bounce.wav'), 24 * 40)
    media('sample-bounce', 'gifs/04_bounce.gif', 'A GIF with a sound file of the same name. Tap to pause.',
          audio='gifs/04_bounce.wav', audio_kind='sfx', audio_ms=24 * 40)
    save_gif(spinner_frames(), os.path.join(out, 'gifs/05_spinner.gif'), 50)
    media('sample-spinner', 'gifs/05_spinner.gif', 'A silent GIF. Drag along the bar to seek.')
    for purpose, card in CARDS:
        items.append({'id': 'card-' + card['id'], 'kind': 'card', 'purpose': purpose, 'format': 'card',
                      'caption': card['front'], 'created_at': CREATED, 'card': card})
    with open(os.path.join(out, 'manifest.jsonl'), 'w', encoding='utf-8') as fh:
        for item in items:
            fh.write(json.dumps(item, ensure_ascii=False) + '\n')
    print(f'{len(items)} items in {out}')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
