# Builds people are testing

APKs that were handed to someone in an issue and may still be installed or downloaded from a
link there. A new build never replaces or deletes them; one is removed only when the repository
owner says so. The current build for the owner lives one level up, in `apk/`.

| APK | Given to | Why |
|---|---|---|
| `GeneralsXZH-android-diag35.apk` | #35 (mad963) | 1.4.0 + render-thread crash diagnostics |
| `GeneralsXZH-android-generals-a8.apk` | #35 (mad963) | GPU frame timer off; confirmed working on Mali-G57 r32p1 |
| `GeneralsXZH-android-generals-a43.apk` | #58, #61, #64, #65 (everyone) | Test build before 1.4.2: tank treads, mods in subfolders and their GameData.ini, Restart speed, AI scripts check, vsync, subtitles |
| `GeneralsXZH-android-generals-a45.apk` | #62, #65, #69 (everyone) | a43 + the screen rate asked from Android for the frame limit (120 Hz screens), Generals special powers of built buildings (battle plans, CIA Intelligence, spy satellite), tank and wheel dust at 60 Hz |
| `GeneralsXZH-android-generals-a46.apk` | #62, #65 (everyone) | a45 + special powers of games saved by earlier builds load ready; terrain shader / cloud texture in the log (`[GX-TERRAIN]`) |
| `GeneralsXZH-android-generals-a47.apk` | #60, #68, #71 (everyone) | 1.4.2 + Bluetooth mouse clicks as mouse clicks, no double click in mouse mode (#60); Generals' Challenge at normal speed on 60 Hz (#68) |
| `GeneralsXZH-android-generals-a48.apk` | #71 (Jayzer74) | a47 + `[GX-PAYLOAD]` in the log: every plane power, transport and command it receives (Generals) |
| `GeneralsXZH-android-generals-a49.apk` | #71, 4PDA (everyone) | a48 + Generals powers no longer fire from the supply plane (#71); system bars and shade usable, game can be minimized; both landscape sides with auto-rotate |
| `GeneralsXZH-android-generals-a50.apk` | #74, #77, #78 (everyone) | a49 + Extras draw distance kept (#74); a mod's Generals.str labels without a language pack (#77); `[GX-SHROUD]` diagnostic (#78) |
| `GeneralsXZH-android-generals-a51.apk` | #82 (everyone) | a50 + Extras "Starting camera height": the height a match starts at; default as the original, the maximum (#82) |
| `GeneralsXZH-android-generals-a52.apk` | everyone | a51 + the frame limiter sleeps to the deadline instead of spinning the last 2 ms of every frame (less heat and battery) |
| `GeneralsXZH-android-generals-a53.apk` | everyone, kingvladder (cheat request) | a52 + Cheats in the in-game Options against the computer only: +10000 money, instant build, reveal map, +1 General point |
| `GeneralsXZH-android-generals-a54.apk` | everyone, kingvladder (cheat request) | a53 + the Cheats button actually shown in games against the computer (the hidden observer no longer counted as a human), placed left of Extras |
| `GeneralsXZH-android-generals-a55.apk` | everyone, kingvladder (cheat request) | a54 + cheats actually applied (the paused Options no longer drop the cheat command) |
| `GeneralsXZH-android-generals-a56.apk` | #78 (generalmilk), everyone | a55 + loading a save no longer takes every object's sight off the map once more (#78) |
| `GeneralsXZH-android-generals-a57.apk` | #73, everyone | a56 + Hero and Camera reset buttons in the army column (#73) |
| `GeneralsXZH-android-generals-a58.apk` | everyone | a57 + fixes found in forks: multiplayer kept alive under the notification shade / overlays, LAN official-map path, terrain LOD typo, sorting pool overflow, foldables |
| `GeneralsXZH-android-generals-a59.apk` | #59 (nxtskippr), #76 (noconsole), everyone | a58 + no crash when a container dies with occupants and no owner (#59); `[GX-PERF-PRERTT]` splits the pre-render update for mods (#76) |
| `GeneralsXZH-android-generals-a60.apk` | #85, #93, everyone | 1.4.3 + network frame limit in the launcher (#93); a mod's own AI scripts over the stock loose ones (#85); Indonesian labels and translation fixes (#91, #92) |
| `GeneralsXZH-android-generals-a61.apk` | #75 (polosugars-sketch), everyone | a60 + movie sound follows the voice volume (muted means silent) and no clicks from a full movie audio queue (#75) |
| `GeneralsXZH-android-generals-a62.apk` | #107 (MaxxWilson), #104 (generalx-x), everyone | a61 + mid-mission saves on maps with animated water load again (#107); cheats in every campaign and General Challenge mission (#104) |
| `GeneralsXZH-android-generals-a63.apk` | Owner, testing #75, #97, #99, #76, #100 and #108 | a62 + initial audio gain, Challenge cue timing and HTTP error handling. Adds music, view timing and LAN desync diagnostics. Both games at 30 and 60 Hz. |
| `GeneralsXZH-android-generals-a64.apk` | Owner and [#97 (Play4FunOnly)](https://github.com/MYSOREZ/GeneralsZH-Android-Port/issues/97#issuecomment-7676258634) and [#75 (polosugars-sketch)](https://github.com/MYSOREZ/GeneralsZH-Android-Port/issues/75#issuecomment-7676277939) | a63 + short speech streams play queued audio even if decoding reaches EOF before playback begins. Both games at 30 and 60 Hz. |
| `GeneralsXZH-android-generals-a65.apk` | Owner, testing caption placement at large interface scales | a64 + in-game captions and typing cursor follow the visible command bar and army column button. Both games at 30 and 60 Hz. |
| `GeneralsXZH-android-generals-a66.apk` | Owner, testing caption placement around the camera cutout and [#99 (BigBossSnake980)](https://github.com/MYSOREZ/GeneralsZH-Android-Port/issues/99#issuecomment-7676917047) | a65 + captions and the typing cursor use the same left safe inset as the FPS HUD. Both games at 30 and 60 Hz. |
| `GeneralsXZH-android-generals-a67.apk` | Owner and [#99 (BigBossSnake980)](https://github.com/MYSOREZ/GeneralsZH-Android-Port/issues/99#issuecomment-7783137859) and [#113 (guzonjojie12-afk)](https://github.com/MYSOREZ/GeneralsZH-Android-Port/issues/113#issuecomment-7833961335) | a66 + OpenAL repeats music after it drains and logs playback and loop failures. Both games at 30 and 60 Hz. |
| `GeneralsXZH-android-rooms-r2.apk` | Owner | Platform selection, manual WSS or registry, both games at 30 and 60 Hz. Build 3567, test channel. A public Rooms v1 server is needed for testing over the internet. |
| `GeneralsXZH-android-rooms-r3.apk` | Owner | Rooms v1 lobby browser and manual address. MOBSIK public directory and browser invitations only. Same four engines as r2. |
| `GeneralsXZH-android-rooms-r4.apk` | Owner | Searchable server browser, private addresses and favorites. Both games, engine 3567, test channel. |
| `GeneralsXZH-android-rooms-r5.apk` | Owner | One Multiplayer entry and a unified service and relay browser. MOBSIK is web discovery only. Engine 3567. |
