"""Writes the demo films for the store screenshots: film.py <de|en> <folder>, one sub folder per film."""
import json, math, os, random, struct, sys, time
lang, out = sys.argv[1:]
def tr(de, en): return de if lang == 'de' else en
def text(t, y=.17, scale=1.0, **k): return dict(dict(id='t' + str(abs(hash(t)) % 9999), text=t, x=.5, y=y, scale=scale, rotation=0, color=-1), **k)
def card(i, kind, end, file=None, **k): return dict(dict(id=i, kind=kind, uri=file and f'file:///data/user/0/com.kaiec.videoapp/files/films/{film}/{file}', source=0, start=0, end=end, volume=1, fps=8, frames=[],
    speed=1, look='NONE', lookAmount=1, speech=[], over=False, layers=[]), **k)
def fx(kind, amount=.5, color=None, beat=False): return dict(kind=kind, amount=amount, color=color, beat=beat)
def pan(x, zoom=1.0, y=0.0): return dict(turn=0, flip=False, fit=False, zoom=zoom, panX=x, panY=y)
def save(name, cards, ago=0, **k):
    os.makedirs(f'{out}/{film}', exist_ok=True)
    json.dump(dict(dict(id=film, name=name, mood='SUMMER', seed=3, aspect='TALL', updated=int(time.time() * 1000) - ago, musicVolume=1, speech=[], scenes=cards), **k), open(f'{out}/{film}/film.json', 'w'))
toys = [f'toys{i:02d}.jpg' for i in range(3, 12)] + [dict(file='toys12.jpg', ms=1000)]

film = 'demo'
said = tr([('Ein See, ein Liegestuhl,', 700, 2500), ('und niemand ruft an.', 2600, 4300)], [('A lake, a deckchair,', 700, 2500), ('and nobody calls.', 2600, 4300)])
def words(t, a, b): l = t.split(); d = (b - a) / len(l); return [[w, int(a + i * d), int(a + (i + 1) * d)] for i, w in enumerate(l)]
save(tr('Endlich Ferien', 'Holiday at last'), [
    card('ente', 'PHOTO', 2600, 'duck.jpg', move='IN', energy=.3, joy=.7, layers=[text(tr('Endlich\nFerien!', 'Holiday\nat last!'), .8, 1.35, enter='STAMP', fx=[fx('GLOW', .7)])]),
    card('see', 'VIDEO', 4600, 'lake.mp4', source=8000, energy=.5, joy=.85),
    card('kater', 'PHOTO', 2400, 'cat.jpg', energy=.45, joy=.75, layers=[text(tr('Zimmerservice?', 'Room service?'), .82, .95, style='HANDWRITING')]),
    card('turm', 'STOPMOTION', 2125, 'stop-toys.mp4', source=2125, frames=toys, energy=.75, joy=.8),
    card('skate', 'VIDEO', 3000, 'skate.mp4', source=6000, energy=1, joy=.95, fx=[fx('HALFTONE', .4)]),
    card('schlaf', 'PHOTO', 3000, 'kitten.jpg', move='OUT', energy=.15, joy=.5, layers=[text(tr('Genug für heute', 'Enough for today'), .16, .95, style='SOFT')]),
], speech=[{'file': 'voice.pcm', 'from': 0, 'to': 5000, 'at': 2700}], cues={'voice.pcm': [{'id': f'q{i}', 'from': a, 'to': b, 'words': words(t, a, b)} for i, (t, a, b) in enumerate(said)]},
   caption=dict(id='caption', text='', x=.5, y=.84, scale=.85, rotation=0, color=-1, style='SOFT'))

film = 'turm'
save(tr('Bauklötze', 'Building blocks'), [# still being shot: five frames so far, one of them held longer
    card('t', 'STOPMOTION', 1000, 'stop-toys.mp4', source=1000, frames=['toys03.jpg', 'toys04.jpg', dict(file='toys05.jpg', ms=500), 'toys06.jpg', 'toys07.jpg'], layers=[text(tr('Bauklötze', 'Building blocks'), .13, 1.1)])], ago=26 * 3600_000, mood='PIXEL')
film = 'krone'
save(tr('Geburtstag', 'Birthday'), [card('k', 'PHOTO', 3000, 'crown.jpg', layers=[text(tr('Alles Gute!', 'Happy day!'), .84, 1.2, style='BRUSH')]), card('l', 'PHOTO', 3000, 'thumb.jpg')], ago=5 * 24 * 3600_000, mood='FUNK')

# the "voice": five seconds of soft noise in the rhythm of syllables, only its length and shape are ever seen
random.seed(1); os.makedirs(f'{out}/demo/voice', exist_ok=True)
open(f'{out}/demo/voice/voice.pcm', 'wb').write(b''.join(struct.pack('<h', int(random.gauss(0, 1500) * abs(math.sin(i / 44100 * 11)))) for i in range(44100 * 5)))
