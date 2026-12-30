# WeTube TV

A Windows helper searches YouTube and the other sources, relays the video, and serves the pages the TV opens in its browser.
Screens: `web/ui.js` (remote, focus, cards), `player.js`, `screens.js`. The JSON behind them: `Api.kt`; lists and history: `Library.kt`, saved in `%APPDATA%\WeTube-TV\library.json`.
`net/`, most of `data/` and `libs/` are copied from github.com/markll911-oss/wetube (GPLv3); so is this project's licence.

- Build and test: `gradle test installDist` (JDK 21).
- Try the pages without YouTube: run `ServerTestKt` from the test classes, then open http://127.0.0.1:8799/.
- Windows package: a jlink runtime made from the conda-forge `openjdk-21.0.9` win-64 jmods
  (`java.se,jdk.httpserver,jdk.crypto.ec,jdk.crypto.mscapi,jdk.unsupported,jdk.dynalink,jdk.zipfs`) as `runtime/`,
  `build/install/wetube-tv/lib` as `lib/`, and `WeTube.bat`.
- Played on the TV on 2026-12-27; YouTube then refused the stream after under a minute (403). `Media` now takes streams from two
  YouTube clients (`Producer.kt`, the extractor) and swaps a refused link for another with the same itag and size.
- "Sign in to confirm that you're not a bot" (LOGIN_REQUIRED) is YouTube refusing the home's address. `YouTubeRepo.saving` keeps guesses (getting videos
  ready, looks, gaps in series, refreshed lists) from YouTube during a rest after a refusal or past 200 requests an hour (`Asked`).
- Signed-in account (Windows): `Account.kt` opens Edge or Chrome with a profile of its own, takes YouTube's cookies once the viewer is in, deletes the profile, and keeps
  them in `%APPDATA%\WeTube-TV\account`. `Media.ask` uses it only during a refusal. `Solver.kt` runs yt-dlp's solver (`solver-*.js`, from the yt-dlp-ejs 0.9.0 wheel)
  in GraalJS; update both and the client versions from yt-dlp when links stop working. Try the window with `WETUBE_BROWSER` and `WETUBE_BROWSER_ARGS`.
- `REFUSE=3` with `ServerTestKt` makes links expire, to watch the player carry on.
- TV app: `TvPackage.kt` makes the .ipk, `TvApp.kt` installs it through LG's Developer Mode (key on 9991, SSH on 9922) from the setup page,
  and extends the Developer Mode time twice a day (LG's ResetDevModeSession address, with the TV's own token). The app only finds this
  computer and opens its pages with `?app=1`. Tested against `FakeDevTv.kt` only. `DEVTV=1` with `ServerTestKt` starts that stand-in too.
- Each version: raise `VERSION` in `Main.kt`, add an entry to `NEWS` in `screens.js`, and put the number in the package's folder name and in `WeTube.bat` (title and first line).
- Raspberry Pi package: `tar --sort=name --owner=0 --group=0 --numeric-owner --exclude='*-24.2.1.jar' -czf releases/wetube-tv-<version>.tar.gz lib` (without GraalJS, which only the account needs) from `build/install/wetube-tv`,
  then its version, name and sha256 in `tv/version.json`, in the same merge. Every Raspberry Pi installs what `main` names within minutes (`tv/update.sh`).
- My videos: `Mine.kt` lists the files in `Videos\WeTube` (Windows) or `videos` in the data folder (elsewhere) and `Server` sends them unchanged,
  so what plays depends on the TV (LG's "AV Format on webOS TV 22"). `MINE=<folder>` with `ServerTestKt` tries it.
- My movies: `Movies.kt` reads external disks (found by how Windows says they are connected) or the folder named on the setup page, and never writes to them.
  Posters (`Posters.kt`) come from a picture beside the film or from Wikipedia, only for names that are surely a film's. Subtitles: `Subtitles.kt`.
  `DISK=<folder>` with `ServerTestKt` stands in for a disk. The disk lookup itself runs only on Windows.
- `search.js`: own keyboard; speech comes only through a focused text box, which the TV fills (`talk`).
- Speed on the TV: `.view` must stay its own layer and nothing may slide, fade or blur while moving about. Sliding over the page's gradient cost about 265 ms of drawing a press on a slowed Chromium 87; a jump costs about 4.

Fonts in `src/main/resources/web/`: Roboto and Noto Sans Arabic, SIL Open Font License 1.1 (`roboto-licence.txt`, `arabic-licence.txt`).
