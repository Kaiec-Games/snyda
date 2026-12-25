# AGENTS.md

Guidance for AI coding agents working in this repository.

## Project

Snyda is an Android app for making short films from clips, photos and stop motion. Kotlin with Jetpack Compose, single module `:app`, minSdk 29, targetSdk 36, Media3 for playback and export, CameraX for the camera. Licensed GPL-3.0-or-later. The applicationId `com.kaiec.videoapp` is fixed because it is the store ID.

Rules the code depends on:
- **Offline.** The manifest removes `INTERNET`. No server, no analytics, no ads. A feature that contacts anyone (so far only the phone's speech recognition) is off until the user allows it in the app, and everything else must work without it.
- **Cards, not a timeline.** Whatever belongs to a shot is stored in its card and moves with it.
- **Simple surface.** Whatever there is a lot of (effects, fonts, music) goes into the browser (`ui/Browser.kt`) as a tile, never as another button in the tools. Of an effect only its strength is visible, the rest is under "More". No manual keyframes.
- **A set value is shown by highlighting its button**, not by repeating it as text.
- **Preview = export.** Both use the same code, and every effect is a function of film time.
- **Everything taken in the app ends up in the gallery**, discarded shots included.
- **Flashes at most every 350 ms** (three per second is the limit for people with epilepsy), even if a template asks for more.
- **Do not name other apps as models or for comparison** in the interface, texts, code, comments, templates or commit messages. Other names are fine where they are needed to explain something.
- **No third-party material without a clear license.** Music and sounds are computed, test pictures come from `store/demo/media`.
- Plain wording: no puns, slogans or mascot.

## Build & run

Needs JDK 17 or 21:

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
./gradlew :app:testReleaseUnitTest   # also writes hoerproben/*.wav to listen to
./gradlew :app:assembleRelease       # shrunk with R8
./gradlew :app:bundleRelease         # for the store
./gradlew :app:assembleProbe         # same shrunk code, but the flows can put films into it
```

Release signing uses `SNYDA_UPLOAD_*` from `~/.gradle/gradle.properties`, otherwise the debug key. `-PsideBySide` appends `.test` to the package ID, so a build fits beside the one from the store. Bump `versionCode` for every upload. Debug builds compute music many times slower.

## Checking a change

- **Unit tests** cover the model, the template language, captions, music, sharing and backup.
- **Flows** (`ablaeufe/`): `aufnehmen.sh` plays all user flows with [Maestro](https://maestro.dev) on one emulator (AVD `Klappe_Test`, or set `AVD`; phone language German) and takes screenshots; `aufnehmen.sh 02 07` only some. Before a release run them on the shrunk code: `APK=../app/build/outputs/apk/probe/app-probe.apk ablaeufe/aufnehmen.sh`. They clear `DCIM/Snyda`, `Movies/Snyda` and backups in `Download` on that emulator. The emulator's gallery needs two videos of 8 and 7 seconds (`ablaeufe/start/*.mp4`).
- In `flows/*.yaml` the comment above `takeScreenshot` is the caption of the picture; `seite.py` builds a page from them. `gesten/` holds and drags via adb, which Maestro can't.

## Languages

English (`res/values`) and German (`res/values-de`), templates in `res/raw` and `res/raw-de`. No interface text in Kotlin; every string goes into both.

## Architecture

**Model.** `film/Film.kt` is immutable and free of Android, therefore testable. `film/Store.kt` saves films as `film.json` and cleans up unused files, `EditorViewModel` adds undo.

**Preview and export.** `film/Pipeline.kt` builds the Media3 composition for both. `Preview` is the player, `Cinema` the full-screen one, `Trim` cuts with the picture at the cut (own player, because the preview only knows the part in use). Media3 counts time inside a clip's effects from the start of the film, not of the clip.

**Drawing.** `Painter` draws everything that lies on the pictures, in the player and export (as a texture in `Veil`) and in the editor. While the film runs, the player shows it all; when it stands still, the player shows the bare picture (`Live.on`) and the editor draws on top what can be touched. Texts and effects reach the running player through `Live.film` without rebuilding it. `Veil` replaces Media3's overlay, which darkens translucent colours.

**Framing and looks.** `Framing.affine` (`film/Look.kt`) is the only place that computes how a picture sits in the frame. Filters are own colour matrices. `Move` is computed in `Pipeline.FramingEffect`.

**Effects** (`film/Fx.kt`). Layer, card and film each have a list `fx`; layers also `enter`/`leave`/`ease`/`pace`; layers and cards a `sound`. `beat` follows the big drum (`Composer.kicks`, the same patterns it plays from).

**Shaders** (`film/Lens.kt`). Effects with `Effect.pass` change the picture itself. `PICTURE` runs before the texts so they stay readable, `ALL` over everything. Each combination gets its own program, unused ones cost nothing. `Fx.optic` says how strong an effect is at a moment; randomness comes from film time (`chance`). `Lab` renders the tiles of the browser with the same shaders. On layers, `Layers` draws glitch, fringes, shine and blur itself.

**Shapes** (`film/Shapes.kt`). `Scene.window` shows a card's picture in a shape; the backdrop is drawn over it with a hole. Photos in shapes are layers (`Layer.shape` + `image`), a video becomes a still.

**Sound is the clock.** The player follows the sound, and doesn't fill gaps in it. If the sound of one clip is a little shorter than its picture, which is normal, the preview stands still forever at a later change from video to photo, without an error. `film/Exactly.kt` therefore makes the sound of every clip exactly as long as its card. Test the preview with clips of different length of sound and picture, sound that begins late and none at all, and let films play to the end. If the player gets stuck all the same, `rememberPreview` starts a new one there, then at the next card; a clip the phone can't decode is replaced by a background. Both are noted in the error report.

**The last picture of a clip must arrive.** The preview changes to the next clip only when the last picture of the current one has passed all effects, and it doesn't tell the effects which one that is. An effect that leaves out pictures therefore stops the preview at the end of the clip, while export works. `film/Thin.kt` leaves out what is too much in fast clips and hands on the last one after a moment. Don't use Media3's `FrameDropEffect`. Changing the speed also holds back the last bit of the sound (`slack` in `Exactly`). Test the preview with clips at 1.5 to 8 times the speed, followed by photos and by other clips, and with a lot of seeking.

**Errors.** `film/Report.kt` collects why Android closed the app and where it crashed; the user can share that from the about page. It must never contain names, texts or paths of films. Video decoders are few on real phones and many on the emulator: thumbnails take two at most.

**Music and sounds** (`music/`). `Composer` and `Carols` (songs with a fixed tune) only write notes into a `Score`, which takes no time. `Studio` turns them into sound: it cuts the score into parts of two bars, computes several at once and puts the file together in blocks. Parts and blocks are named after everything that goes into them, so after a change only those that sound different are computed and the rest is copied from the previous file (`Wav` keeps a list of the blocks behind the sound). This only works while a change stays local: `Grid` puts bars on whole samples and lets only the last 16 beats make up for the length of the film, `Levels` reads mood and energy in steps, chance is drawn per bar. `onlyChangedPartsAreMadeAnew` guards that. `Takes` keeps tones that repeat, `Synth` makes them, `Sfx` the noises.

Voices and noises are not in that file. `MixProcessor` adds them while the film plays or is exported and sets the music to its volume, so changing them needs no new file. A whole new piece for a long film still takes many seconds on an older phone, so the preview starts without music and gets it later (`Pipeline.makeSound`), and `Workshop` lets only one be made at a time and drops outdated ones. Never let the picture wait for the sound, never start such work without `Workshop`, and never hold a whole soundtrack in memory, or long films crash. After changes to notes raise `MUSIC_VERSION` in `Pipeline.kt`, after changes to how the same notes sound also `VERSION` in `Studio`. In loops over samples copy fields into local variables and move whole arrays; single values into a `ByteBuffer` are ten times slower on Android.

A carol is a `Mood` with a `Song`: tune and chords as text in C, only tunes in the public domain, never someone's arrangement. `Carols.Plan` picks verses, shortened verses (`cuts`) and an introduction so that the song ends with the film. Sounds with `loop` last as long as their card or layer, those with `lead` end exactly when it appears.

**Balance** (`Film.balance`, on by default). `film/Balance.kt` is free of Android and only knows levels: it makes clips equally loud and computes how far the music steps back all through the film. `film/Loudness.kt` decodes the sound of the used parts once and keeps the levels in files. What isn't measured yet counts as normally loud, so the preview starts without waiting (`Pipeline.Sound.unheard`). All pieces of a clip get the same volume, or cuts would be heard; noise that is hardly there is not raised.

**Voice** (`film/Voice.kt`, `Film.spoken`). There is one running track (`Film.speech`, film time) and pieces pinned to a card (`Scene.speech`, relative to its start). `pinSpeech`/`unpinSpeech` convert between them and cut in pauses. Recording with a card selected is for that card and stops at its end. A new recording replaces what was heard there. Pinned pieces win over the track. Recordings are 16 bit, mono, 44.1 kHz, no header.

**Pictures over a clip** (`Scene.over`, `Film.slots`). Such a card covers the start of the next one and takes no film time of its own.

**Shared UI rules** (`ui/Widgets.kt`, `ui/Kept.kt`). For anything that changes use `zoom`, `fade` and `spin`, never `scale`, `alpha` or `rotate`: those drop their layer at 1 or 0, and a button that was just selected can vanish. Settings one expects to find again are `Kept`: saved when tapped, not when done. Rows of buttons wrap as a whole (`FlowRow`) or scroll. Check with a held finger (`adb shell input swipe X Y X Y 220`) and on a narrow screen (`wm density 480`).

**Automatic cut** (`film/Auto.kt`, `ui/AutoScreen.kt`). Chooses from up to 100 clips and photos and returns an ordinary film whose cuts are on the beat; what is left over is in `Film.spare` and offered wherever a clip is chosen (`Film.take`). `Auto` and `Sight` are free of Android and tested. No model is involved: `Sight` measures sharpness, light, movement of the camera and similarity, `Eyes` decodes only the pictures that are stored whole and a few after each. What was seen (`Eyes`) and heard (`Loudness`) is kept in small files per clip; raise their `VERSION` when measuring changes. The result must be the same for the same seed, and marking one picture must not exchange the others (`kept`).

**Stop motion** (`stopmotion/`). Pictures are rendered into a clip. Each `Frame` can have its own time, otherwise `fps` applies. Cuts fall between frames only (`Scene.edges`); shooting on continues with the frames left after the cut (`usedFrames`).

**Camera** (`ui/CaptureScreen.kt`, `film/Gallery.kt`). One for all places. With `Shot`s it goes from place to place, shows wish and length and stops by itself. The app stays upright, a sensor notices phones held sideways. While filming, the preview must be 16:9 like the video, or both show different parts. Recordings go straight to `DCIM/Snyda` and the film points there; finished films go to `Movies/Snyda`. `Pipeline.madeNow` dates every export: Media3 would copy the date of the first clip, and galleries would sort the film in years ago.

**Captions** (`film/Captions.kt`). A `Cue` belongs to a recording (its time) or, where nobody speaks, to a card. `Film.captions` computes film times. A cut can split a cue, so it keeps its word times. A cue without words means: something was said but not understood. `Film.caption` is only look and place, `null` = hidden.

**Recognition** (`film/Recogniser.kt`). Only services that work on the device, from Android 13, word times from 14. Order: Android's own on-device choice, then `com.google.android.as` and `com.google.android.tts`; others are never used because they might send the voice away. Peculiarities: one `SpeechRecognizer` for the whole run, `EXTRA_SEGMENTED_SESSION` (or only the last part arrives), and clear pauses are recognised separately (or words after them go missing). `tts` can't list its languages (error 14) and reports a missing one only when started (error 13); its download window has to be opened by the app (`Recogniser.loader`).

**Templates and Filmscript** (`film/Script.kt`, `res/raw/guide.txt`). A template is a film with empty cards (`Kind.EMPTY`); cards with the same `slot` share one clip that runs on from card to card. The language is JSON; the guide is both the instruction for an AI and the description of the language, and `ScriptTest` checks that it fits the reader. Unknown things are left out and noted in English. Change reader, guide and test together; raise `filmscript` only if old templates would be read differently. `Script.write` is the way back. Not in the guide, because an AI doesn't need them: `author`, `license`, `variation`, `music_volume`, `over`, `"width": "auto"` and `stickers`.

**Sharing** (`film/Share.kt`, `ui/ShareScreens.kt`, `ReceiveActivity`). As `.filmscript` (plain JSON) or QR code (`FILMSCRIPT1:` + Base45 + Deflate). Larger templates and those with stickers go as a file only. Receivers look first and add then.

**Backup** (`film/Backup.kt`, `ui/BackupScreen.kt`). A zip of the films' folders with the clips from the gallery inside, because access to those ends with an uninstall. `Archive` is free of Android and tested. `film.json` comes last in its folder, so a cut-off file still gives the complete films. Restored clips stay in the film's folder as `clip-*`. Restoring never overwrites anything.

**Stickers from Sdigga.** Snyda starts `com.kaiec.stickerapp.action.PICK_STICKER` and gets a sticker's URI back.

## Security and data

- Only the launcher and `ReceiveActivity` are exported; the latter takes foreign templates, `content://` only. No Android backup, no device transfer; the user makes a backup file in the app.
- File names in `film.json` are checked (`safe()`), those in a backup by `Archive.NAME`; clips from a backup can only be files of their own film. Shared templates are never read as `film.json`, only through `Script`: numbers and sizes are limited, stickers are decoded and saved anew under own names.
- Leaving a film deletes unused recordings, pictures and clip permissions (`Store.clean`). Spoken text never goes into the log.

## Fonts and libraries

A new font needs: the file, an entry in `Style`, two names, a word in `guide.txt`, its license in `lizenzen/` and a line in `ui/AboutScreen.kt`. A new library: the last two.

## Store assets

`store/listing.md` holds the texts (en-US, de-DE). `make.sh` draws icon and banners, `screens.sh` takes the screenshots from the demo film in `demo/`, `check.py` checks lengths and sizes. Needs headless Chrome, ffmpeg and ImageMagick.
