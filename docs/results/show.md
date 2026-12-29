# The show: many games that play by themselves, on video

First with [twelve games](#twelve-games), then with [sixteen games and music](#sixteen-games-and-music).

## Twelve games

2026-12-28, the same PC as in [step 8](step-8.md). **Twelve games of all five supported versions ran at once, each doing something different from the others 20 steps a second, and every check was right.** The video shows all of them with their sound. It isn't in this repo.

| | |
|---|---|
| Games | 26.4.1, 1.20.4 (2), 1.21.1 (2), 1.20.1 and 1.12.2 (6) |
| Until all were ready | 68 s, four at a time. Each took 15 to 32 s |
| Camera turns, key presses, clicks and typed parts | 26,454 in about two minutes; 33 to 46 a second in each game while it plays |
| Pictures a second of each window | 26 to 29, of the 30 that the games draw |
| Least free memory | 6.0 GB, of 17.4 GB at the beginning |
| Slowest `mc_status` | 0.13 s |

### What they do

Fifteen things (seventeen now, with doors and pistons), in `tools/player.py`: random walls, breaking a house, a mosaic, redstone (a lever, dust, three repeaters and lamps), note blocks, TNT, fence gates, animals, rockets, snowballs, everything mixed, a chest, crafting, option switches, and typing in the chat. A game gets one that no other game does at that moment. Most of them end with a question to the world: are the lamps lit, is the mosaic complete, did all lines arrive?

### What it needed

- **`mc_play`.** Single calls take several ticks each, about five actions a second. This tool hands the game a list of steps, and the game plays one a tick.
- **Memory by size.** The bridge counted 4 GB for each start, and 3 GB for each game still loading. Now it counts what the game's `-Xmx` lets it take, so four small games can load at once. It never asks for more than before.
- **Flat template worlds**, made in advance.

### What went wrong first

- `mc_play` began the next step before a slow game had read the last key, so blocks went missing. It waits for that now.
- The script waited a fixed number of ticks after its commands. Under load the game's server was later than that. It waits for the server's answer now.
- Random digging led two players into the void. They dig only far from their feet now.
- Copying the pictures in Python gave 10 a second. Now ffmpeg records each window by itself, and the video is put together at the end.
- Windows' recording of a program's sound leaves out processes that start later, so each game gets a recording of its own.

## Sixteen games and music

The same day. **Sixteen games filled the whole screen, 4 by 4, played at random, and then played a minute of Grieg's "In the Hall of the Mountain King" together.** Every sound is something that a player does in a game: hitting note blocks, pulling a lever that moves pistons, opening doors and gates, pressing buttons, placing and breaking blocks, throwing snowballs, clicking in a menu, launching rockets. At the end TNT goes off in every world.

| | |
|---|---|
| Games | 26.4.1, 1.20.4, 1.21.1, 1.20.1 and 1.12.2 (12) |
| Until all were ready | 90 s, four at a time |
| Actions | 33,720 in three and a half minutes |
| Bass, chords and three of the four melody instruments | half of their sounds within 2 to 6 ms of their moment, nine of ten within 13 ms |
| The flute | half within 16 ms, nine of ten within 31 ms |
| The other sounds | half within 2 to 32 ms. Doors and pistons aren't measured: their sounds begin too slowly |
| Pictures a second of each window | 27 to 29 |
| Least free memory | 4.2 GB, of 17.3 GB at the beginning |
| Slowest `mc_status` | 0.21 s |

The notes of the first 8 seconds of the melody were read back from the video's sound: all 26 are right. One of about 400 other checks failed: a script gave the game only three ticks to say whether a block is there. It waits longer now; the show wasn't recorded again after that.

### How they play in time

- **A clock in `mc_play`.** A step can have a moment (`at`, counted from `start_time`) instead of the next tick.
- **Tuning.** Each game plays twelve sounds at known moments. The recording of that game tells how long its sounds take, 90 to 280 ms, and when its 20 ticks a second are.
- **Seats.** A game can only act on its ticks, so it can be up to 25 ms off. The games that tick at nearly the same time as the bass get the melody and the chords, and the song starts when it suits them best.
- **Listening.** Now and then all sounds of a game come one tick later than before. So each game plays in phrases of about 6 seconds, listens to itself, and corrects the next one. That happened 11 times.

`tools/orchestra.py` has the parts and `tools/song.py` the timing. A song is a small JSON file: see `tools/songs/mountain-king.json`, and `--song` for one of your own. Mind who owns a song before you publish it; this one is in the public domain.

## Try it

```
uv run --project server python tools/show.py fabric-1.20.4@768M forge-1.12.2@320M --games 4 --parts harp,bass,piston,door --seconds 30 --video show.mp4
```

The profiles need what [step 8](step-8.md#try-it) says, best with a flat `world`. Windows 10 2004 or newer, with ffmpeg 8 or newer. Only the games' own windows and sound are recorded. The windows stay in front of everything until the end. Minecraft's own music is off, because it isn't ours to put into a video.
