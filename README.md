# Snyda – videos and stop motion for Android

Make short films from clips, photos and stop-motion shots. A film is a row of cards: one card is one shot, and its text, sound and voice move along with it. Everything happens on the phone, the app has no internet permission.

## Features

- **Cards** – video, photo, stop motion or title; trim to the exact frame, split, reorder, change the speed or type how long a shot should last. Portrait, landscape and square.
- **Pictures over a clip** – lay pictures over a clip while its sound keeps running.
- **Stop motion** – shoot frame by frame with the previous frame showing through, fixed focus and exposure, own time per frame, insert, duplicate, delete, keep shooting later.
- **Music** – composed on the phone in 11 styles, to the length of the film. Two curves set how intense and how happy it is; cuts can land on the beat. Eight Christmas carols with public domain tunes are arranged the same way.
- **Effects** – more than 20 for texts, cards and the whole film, ready-made combinations, filters, 16 synthesised sounds. Effects can follow the drum.
- **Text** – 12 fonts, shapes, entrances, stickers (also straight from [Sdigga](https://github.com/Kaiec-Games/sdigga)).
- **Voice and captions** – record over the whole film or for one card; type captions or let the phone's own speech recognition write them, only after the user agrees.
- **Templates** – fill a finished one or save your own film as one, share them as a file or QR code. They are written in a small JSON language that an AI app of your choice can write too.
- **Backup** – all films and templates with their clips in one file, to bring back after a reinstall or on another phone.
- **Languages** – English and German; follows the phone's language or the per-app language setting (Android 13+).

## Build

Requires the Android SDK (API 36) and JDK 17 or 21.

```sh
./gradlew :app:installDebug             # build + install on a connected device/emulator
./gradlew :app:testReleaseUnitTest      # unit tests
```

Debug builds compute the music many times slower. To judge speed, use a release build.

## Code map

| Path | What |
|---|---|
| `film/Film.kt` | the film as an immutable model, no Android in it |
| `film/Pipeline.kt` | preview and export, the same composition for both |
| `film/Fx.kt`, `Painter.kt`, `Layers.kt`, `Lens.kt` | effects, drawing, shaders |
| `film/Script.kt`, `res/raw/guide.txt` | the template language and its description |
| `film/Captions.kt`, `Recogniser.kt`, `Voice.kt` | captions, speech recognition, recording and mixing |
| `music/` | synthesiser, composer, sound effects |
| `stopmotion/` | stop-motion camera |
| `ui/` | editor, start page, camera, sharing |
| `ablaeufe/` | user flows, played on an emulator as interface tests |
| `store/` | store listing, images and the scripts that make them |

How things work inside, and the rules behind them, is in [AGENTS.md](AGENTS.md).

## Third-party licenses

The ⓘ button on the start page lists all fonts and libraries with their license texts (`lizenzen/`, `ui/AboutScreen.kt`). There are no recorded sounds or samples: music and effects are computed. The tunes of the carols are in the public domain (sources in `music/Carols.kt`), the arrangements are our own.

## License

Copyright © 2026 Kai Eckert

Snyda is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version. See [LICENSE](LICENSE) for the full text.
