#!/usr/bin/env python3
"""Der Beispielfilm, mit dem die meisten Abläufe beginnen. Mit "stimme" ist schon etwas eingesprochen."""
import json, sys, time
W = "file:///data/user/0/com.kaiec.videoapp/files/films/demo/"
def karte(i, kind, end, **k): return dict(dict(id=i, kind=kind, source=0, start=0, end=end, volume=1, fps=8, frames=[], speed=1, look="NONE", lookAmount=1, speech=[], over=False, layers=[]), **k)
stimme = [dict(file="stimme.pcm", **{"from": 0}, to=7900, at=500)] if "stimme" in sys.argv else []
print(json.dumps(dict(id="demo", name="", mood=None if stimme else "SUMMER", seed=1, aspect="TALL", updated=int(time.time() * 1000), musicVolume=1, speech=stimme, scenes=[
    karte("titel", "TITLE", 2500, layers=[dict(id="t", text="Unser Tag", x=.5, y=.5, scale=1.6, rotation=0, color=-1)]),
    karte("katze", "VIDEO", 5000, uri=W + "katze.mp4", source=8000),
    karte("hund", "VIDEO", 4500, uri=W + "hund.mp4", source=7000, start=500)])))
