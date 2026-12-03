# Desdemona risk check

Date: 2026-12-02. Machine: macOS 27.2 arm64, Xcode installed, Node 26.13.1, npm 11.20,
Clojure CLI 1.12.7, OpenJDK 27. Versions installed: rustup 1.29.3 (still an x86_64 binary,
see notes), rustc / cargo 1.100.1 with `host: aarch64-apple-darwin`, `@tauri-apps/cli`,
`@tauri-apps/api` and the `tauri` crate 2.13.0, `tauri-build` 2.8.0, `tauri-plugin-log` 2.10.2,
shadow-cljs 3.5.15 (ClojureScript 1.12.145, Closure Compiler v20261021),
`no.cjohansen/replicant` 2026.07.1, Playwright 1.65.2 with its WebKit.

The page tested here is a throwaway (`hello`, `tauri:`, `worker:`, `launches:`, `menu:`);
`src/desdemona/main.cljs` and `worker.cljs` are replaced in the next task. *(Superseded: they
were replaced in Task 4, not Task 2.)*

## Results

| Check | Result | How it was checked |
|---|---|---|
| Step 1. Rust | **Pass** | `cargo -V` → `cargo 1.100.1`; `rustc -vV` → `host: aarch64-apple-darwin`, binary is Mach-O arm64. Needed `--force-non-host` (see notes). |
| G1. `npm run web`, page in WebKit | **Pass** | `npm run shots` (Playwright WebKit, `dev/shots.mjs`) printed `hello` / `tauri: no` / `worker: pong` / `launches: 1`; `docs/screenshots/scaffold.png` read and shows that text, light grey on black. *(Superseded: the screenshot was removed with the throwaway page in Task 4 and is no longer in the repository.)* |
| G2. `npm run dev` window | **Pass by program; not yet checked by eye** | Rust dev build finished (`Finished dev profile ... in 52.01s`, `Running target/debug/app`), no errors in the log. Page text read from inside the Tauri web view (see "Reading the Tauri web view"): `hello`, `tauri: yes`, `worker: pong`, `launches: 1`, `menu: built`; body computed `rgb(0, 0, 0)` on `rgb(230, 230, 230)`; `window.__TAURI_INTERNALS__` present. **Dark window with no white flash: not yet checked by eye.** |
| G3. Menus | **Menu built without error; not yet checked by eye** | Same eval showed `menu: built`, i.e. the `Menu.new` ... `setAsAppMenu` promise resolved. **Game menu visible, New Game and Cmd+N showing `menu: new-game`, Cmd+Q quitting: not yet checked by eye.** |
| G4. `npm run build` | **Pass** | Exit 0; `Finished release profile ... in 1m 28s`; bundle `Desdemona.app (10.10 MiB)`. `find dist -name cljs-runtime` printed nothing. `du -sh dist` → `220K` (`shared.js` 112 KB, `main.js` 91 KB, `worker.js` 146 B, plus `manifest.edn`, html, css). No `devtools` or `figwheel` in `dist/js`. |
| G5. Packaged `.app` | **Pass by program; not yet checked by eye** | `open .../bundle/macos/Desdemona.app`, `pgrep` found `Desdemona.app/Contents/MacOS/app`, `osascript -e 'quit app "Desdemona"'` left no process. Read the app's localStorage from disk (see notes): after three launches `desdemona.launches` = `1`, `2`, `3`, and `desdemona.worker` = `pong`. So the worker answers from `tauri://localhost` and localStorage persists between launches: **no `tauri-plugin-store` needed.** **Window look and the on-screen text: not yet checked by eye.** |
| G6. Playwright WebKit | **Pass** | `npm i -D playwright && npx playwright install webkit` worked; `npm run shots` wrote the screenshot. |
| G7. Test runners | **Pass** | `npm test` exits 0: `clojure -Srepro -M:test` → `Ran 0 tests`, then `shadow-cljs compile test` and `node out/node-tests.js` → `Ran 0 tests`. Neither runner minds a missing `test/` directory, so no placeholder test was added. |

App identity checked in the bundle: `CFBundleIdentifier` `com.jonathanhuston.desdemona`,
`CFBundleName` `Desdemona`; signature `adhoc` (unsigned build, no `APPLE_*` variables set).
`grep -ril othello` over `dist/`, the `.app`, `src/`, `public/`, `package.json` and
`tauri.conf.json`: nothing.

## For Jonathan to check by eye (Task 1; superseded by "Still to be checked by eye" at the end)

1. `npm run dev`: the window opens dark (no white flash) and shows `hello`, `tauri: yes`,
   `worker: pong`, `launches: N`, `menu: built`.
2. In that window: a **Game** menu with **New Game**; choosing it, and pressing Cmd+N, both
   change the last line to `menu: new-game`. The app menu has About and Quit; Cmd+Q quits.
3. `npm run build`, then open `src-tauri/target/release/bundle/macos/Desdemona.app`: dark window,
   `worker: pong`, `tauri: yes`; quit and reopen, `launches:` is one higher (it was 3 after
   Claude's runs).

## Notes

### Rust

- `rustup self update` took rustup from 1.26.0 to 1.29.3 but it stays the **x86_64 build**,
  running under Rosetta (`warn: Rustup is not running natively`). It therefore believes the host
  is x86_64, and `rustup default stable-aarch64-apple-darwin` refused with
  `toolchain 'stable-aarch64-apple-darwin' may not be able to run on this system`.
  `rustup default stable-aarch64-apple-darwin --force-non-host` worked; the toolchain itself is
  native arm64. The rustup warning repeats on each call and is harmless. Reinstalling rustup
  natively would silence it (not done: beyond what was approved).
- First `tauri dev` build: 344 crates, about a minute (`52.01s` reported once the downloads were
  done). First release build: `1m 28s`. `src-tauri/target/` is 3.0 GB after both.
- `tauri init` generated a Cargo package called `app`, so the executable inside the bundle is
  `Contents/MacOS/app` and `pgrep Desdemona` does not find it; match on `Desdemona.app` instead.
  *(Superseded in Task 7: `mainBinaryName` makes it `Contents/MacOS/Desdemona`; see "Binary
  name" and "Launch" under Packaging.)*
- `lib.rs` (as generated) adds `tauri-plugin-log` in debug builds only.

### Reading the Tauri web view

- shadow-cljs 3.5.15 has **no `cljs-eval` CLI action** (`npx shadow-cljs cljs-eval` just prints
  the help). The equivalent that works, with `npm run dev` running:

  ```bash
  npx shadow-cljs clj-eval '(shadow.cljs.devtools.api/cljs-eval :app "(.-innerText (js/document.getElementById \"app\"))" {})'
  ```

  It connects to the running server and evaluates in the runtime of build `:app`. With only
  `tauri dev` running, `(shadow.cljs.devtools.api/repl-runtimes :app)` lists two runtimes, both
  with the WKWebView user agent (no `Version/... Safari` suffix): `:host :browser` (the page)
  and `:host :browser-worker` (the worker). The eval went to the page. If a browser tab on
  `localhost:8280` is also open there are more runtimes, so close it first.
- The packaged app is a release build with no shadow runtime. Its localStorage lives in
  `~/Library/WebKit/com.jonathanhuston.desdemona/WebsiteData/Default/<hash>/<hash>/LocalStorage/localstorage.sqlite3`
  (origin file reads `tauri localhost`); values are UTF-16LE blobs:
  `sqlite3 "file:<that>?mode=ro" "select key, cast(value as text) from ItemTable"`.
  The throwaway page writes the worker's reply to `desdemona.worker` only so that this could be
  read; the dev origin `localhost:8280` did not appear there.

### shadow-cljs, deps.edn and the user deps.edn

- With `:deps {:aliases [:cljs]}`, deps.edn must carry `thheller/shadow-cljs` (here in the `:cljs`
  alias); `:source-paths` / `:dependencies` in shadow-cljs.edn would be ignored.
- The shadow-cljs launcher runs `clojure -M:cljs ...` **without `-Srepro`**, and there is no
  option for it. `~/.clojure/deps.edn` has top-level `:deps` (ClojureScript 1.12.145,
  figwheel-main 0.2.20, rebel-readline(-cljs) 0.1.11), so these leak into every shadow-cljs run:
  the classpath gains about 60 jars (figwheel, Jetty 11, ring, jline, `binaryage/devtools 1.0.5`
  ...). No shared jar changes version (diff of `clojure -Spath -M:cljs` with and without
  `-Srepro` shows only additions), and ClojureScript is 1.12.145 either way.
- Visible effect: shadow-cljs auto-preloads **cljs-devtools** when it finds it on the classpath,
  so the *dev* page and worker log `Installing CLJS DevTools 1.0.5` and a WebKit warning
  `Feature :formatters cannot be installed`. Harmless, and absent from the release build
  (checked: no `devtools` in `dist/js`). If it becomes a nuisance: move the `:deps` out of
  `~/.clojure/deps.edn` into an alias, or have the `:cljs` alias use `:replace-deps`.
- The JVM tests use `clojure -Srepro`, so they are not affected.
- A `:browser` worker module needs nothing beyond `:web-worker true`: the page loads
  `shared.js` then `main.js`, and `(js/Worker. "/js/worker.js")` works both from
  `http://localhost:8280` and from `tauri://localhost` in the packaged app.
- `:test` has no `:autorun` (with it, the exit code of the node run is lost); `npm test` runs
  `node out/node-tests.js` itself.
- Closure Compiler and JDK 27 print `sun.misc.Unsafe` deprecation warnings at each start. Harmless.

### Tauri

- `tauri init --ci` wrote Tauri 2 names (`frontendDist`, `devUrl`, `capabilities/default.json`
  granting `core:default`). `core:default` was enough for the JavaScript menu API: no extra
  permission was needed for `Menu`, `Submenu`, `MenuItem`, `PredefinedMenuItem`, `setAsAppMenu`.
- The About item is `PredefinedMenuItem.new({item: {About: null}})` (not the string `"About"`);
  `Quit` is a string. On macOS the first submenu becomes the app menu whatever its text.
- `app.security.csp` stays `null` as generated.
- `dist/js/manifest.edn` (2.6 KB) ships in the bundle; harmless. *(Superseded in the final fix
  wave: `build:web` now removes it.)*

### Git

- The `.gitignore` line `Icon?` (for the macOS `Icon\r` file) also matched `src-tauri/icons/`
  because `core.ignorecase` is true here, so the generated icons were silently left out of the
  first commit and a fresh clone could not `tauri build`. Fixed with `!src-tauri/icons/` after it.

## Search speed (Task 5)

Date: 2026-12-03, same machine. `best-move` with `standard-eval`, a 1000 ms `stop?`, no depth
limit, from the opening and from the `dev/shots.mjs` midgame (17 stones, Dark to move). Figures
are the steadier of three rounds (`dev/desdemona/bench.cljc`; WebKit through `node dev/play.mjs
bench`, which posts Hard's request to `/js/worker.js` from the page and times it from the post,
so its nodes/s includes starting the worker).

| Runtime | Opening: depth, nodes/s | Midgame: depth, nodes/s |
|---|---|---|
| JVM (`clojure -Srepro`, after warm-up) | 9, ~20,700 | 6, ~24,100 |
| node, shadow `compile` (dev) | 7, ~7,200 | 5, ~8,700 |
| node, shadow `release` | 7, ~7,000 | 5, ~8,400 |
| WebKit worker, dev server (`npm run web`) | 7, ~4,400 | 5, ~5,600 |
| WebKit worker, release (`dist/` served by `python3 -m http.server`) | 7, ~6,000 | 5, ~6,700 |

The threshold (depth 5 from the opening in a second, release build in WebKit) is met with room
to spare, so `rules.cljc` was left as it is. Its `play` still runs a full `legal-moves` scan to
check legality and then computes the flips again: that is the first place to look if a later
evaluation or variant needs more speed.

How to rerun:

- JVM: `clojure -Srepro -Sdeps '{:paths ["src" "dev" "test"]}' -M -m desdemona.bench`
- node: `npx shadow-cljs release bench && node out/bench.js` (build `:bench` in `shadow-cljs.edn`;
  the same command as in `dev/desdemona/bench.cljc` and `CLAUDE.md`. `compile bench` also runs
  and gives the dev-build figure in the table.)
- WebKit: `npm run web` then `node dev/play.mjs bench`; for the release build,
  `npm run build:web`, `python3 -m http.server 8391 -d dist`, `URL=http://localhost:8391 node dev/play.mjs bench`.

`dev/play.mjs` scenario 7 counts `requestAnimationFrame` frames on the page during a Hard think
to show the page's thread is free while the worker searches: 60 in the second, the same as idle,
against both the dev server and the release build. One earlier dev-server run counted exactly 30
(the idle count was not taken that run), so headless WebKit's frame rate itself can halve; the
check asks for at least 30.

## Polish (Task 6)

Date: 2026-12-03, same machine.

### Playwright's WebKit screenshots ignore backface-visibility

A stone is two faces in a `preserve-3d` disc, the back one hidden with `backface-visibility`.
`page.screenshot` in Playwright's WebKit (1.65.2, headless or headed) paints the page without
compositing and ignores `backface-visibility`: both faces paint and the Light face, last in
the DOM, covers every stone. A lone `rotateY(180deg)` square with `backface-visibility: hidden`
still shows. WebKit itself is right: `document.elementFromPoint` returns the front face, and a
**screencast frame** (`page.screencast.start({onFrame})`, the composited page, as the Mac window
draws it) shows the correct faces. So `dev/shots.mjs` saves screencast frames (1x, JPEG at
quality 100, converted to PNG with `sips`), and `dev/polish.mjs` checks the faces with
`elementFromPoint`. Do not go back to `page.screenshot` for anything with stones in it.

### Menu

`core:default` was enough for everything the menu does here (`CheckMenuItem`, check items in
submenus, `setChecked`, `setEnabled`, `isChecked`, `isEnabled`, predefined Hide, Hide Others,
Show All, Minimize, Close Window, Quit, `{About: null}`): no permission was added. Predefined
items are given their text (`About Desdemona`, `Hide Desdemona`, `Quit Desdemona`) because muda
otherwise names them from the process, which in `tauri dev` is `app`.

Checked from the REPL inside `npm run dev` (route as in "Reading the Tauri web view", with the
code in a file and `(cljs-eval :app (slurp "file") {:ns 'desdemona.menu})` to avoid quoting):
`(status)` → `:built`, `(isTauri)` → `true`; after dispatching `:set-level :easy`,
`:set-player`, `:set-show-legal` and a move, `isChecked`/`isEnabled` on the native items matched
`menu-state` (Easy checked, Medium and Hard not; Undo enabled), and unchecking Easy natively
then re-showing put the check back. The prefs written to the dev web view's localStorage were
put back to the defaults afterwards.

The packaged app removed `desdemona.launches` and `desdemona.worker` from its localStorage on
its first launch with this build (read from disk as above: the table was empty after quitting).

### For Jonathan to check by eye (Task 6, Step 7; folded into the list at the end)

In `npm run dev` (and, for the last item, the packaged
`src-tauri/target/release/bundle/macos/Desdemona.app`):

1. Stones turn smoothly and in sequence, nearest first; a new stone grows in; nothing jumps or
   flashes on New Game or Undo (on Undo the stones turn back all at once).
2. The window stays responsive while Light thinks on Hard.
3. The menu bar: **Desdemona** (About Desdemona, Hide Desdemona, Hide Others, Show All, Quit
   Desdemona), **Game** (New Game ⌘N, Undo ⌘Z, Dark ▸ Human/Computer, Light ▸ Human/Computer,
   Level ▸ Easy/Medium/Hard, Show Legal Moves ⌘L), **Window** (Minimize, Close Window). No
   Edit or Help menu.
4. Every menu item works, and its check mark follows the buttons both ways; choosing the item
   already checked leaves it checked; Undo is greyed out exactly when the Undo button is.
5. Cmd+N, Cmd+Z, Cmd+L, and plain N, U, L work (N, U, L also in the browser).
6. Settings (who plays each side, the level, Show Legal Moves) survive quitting and reopening;
   the game in progress does not.

## Packaging (Task 7)

Date: 2026-12-03, same machine. Signed with the Developer ID Application identity from the
keychain (`security find-identity -v -p codesigning` lists exactly one), passed as
`APPLE_SIGNING_IDENTITY` for the one command; no other `APPLE_*` variable set. Not notarised,
no dmg: those wait for Jonathan. Team identifier written `<team>` below.

| Check | Result | How it was checked |
|---|---|---|
| Icon | **Pass** | `src-tauri/app-icon.svg` (1024 px; 824 px tile, radius 185, a Dark and a Light stone) → `npx tauri icon src-tauri/app-icon.svg`. It also wrote `icons/android/` and `icons/ios/`, deleted; it added `64x64.png`, kept. `icon.png` (512 px) and `32x32.png` read: the two stones are distinct at 32 px. `git status` showed the icons tracked and no `Icon\r`. |
| Binary name | **Pass** | `mainBinaryName: "Desdemona"` (in the 2.13 schema). Build log: `Built application at: .../target/release/Desdemona`; `Contents/MacOS/` holds only `Desdemona`; `CFBundleExecutable = Desdemona`. Cargo package still `app`; no change to `src-tauri/src/`. |
| Info.plist | **Pass** | `PlistBuddy -c Print`: `CFBundleIdentifier = com.jonathanhuston.desdemona`, `LSMinimumSystemVersion = 13.1`, `LSApplicationCategoryType = public.app-category.board-games` (from `bundle.category: "BoardGame"`), `CFBundleIconFile = icon.icns`, `NSHumanReadableCopyright = © 2026 Jonathan Huston`, versions `0.1.0`. `shortDescription` does not appear in the plist. |
| First signed build | **Fail, then fixed** | `Error failed to bundle project: failed to remove extra attributes from app bundle: failed to run xattr: option -r not recognized`. `which -a xattr` → `/opt/anaconda3/bin/xattr` (a Python script) before `/usr/bin/xattr`. Tauri runs `xattr -cr` only when signing, which is why G4's unsigned build never met it. |
| Signed build | **Pass** | `PATH="/usr/bin:$PATH" APPLE_SIGNING_IDENTITY="$ID" npm run build`: exit 0, no keychain prompt held it up, `Desdemona.app (10.04 MiB)`. Tauri printed: `Warn skipping app notarization, no APPLE_ID & APPLE_PASSWORD & APPLE_TEAM_ID or APPLE_API_KEY & APPLE_API_ISSUER & APPLE_API_KEY_PATH environment variables found`. |
| `codesign --verify --deep --strict -v` | **Pass** | `valid on disk`, `satisfies its Designated Requirement`. |
| `codesign -d --verbose=2` | **Pass** | `Identifier=com.jonathanhuston.desdemona`; `flags=0x10000(runtime)` (hardened runtime); `Authority=Developer ID Application: Jonathan Huston (<team>)` → `Developer ID Certification Authority` → `Apple Root CA`; a secure `Timestamp`; `TeamIdentifier=<team>`. |
| Gatekeeper | **As expected** | `spctl -a -vv` → `rejected`, `source=Unnotarized Developer ID`. Notarising is what turns this into an accept. |
| Release contents | **Pass** | `find dist -name cljs-runtime`: nothing. `grep -ril othello` over the `.app` and `dist/`: nothing. `du -sh`: app `10M`, `dist` `324K`. |
| Launch | **Pass by program; not yet checked by eye** | `open` the app; after 5 s `pgrep` found `.../Desdemona.app/Contents/MacOS/Desdemona`; `osascript -e 'quit app "Desdemona"'` left no process. |
| `npm test` | **Pass** | JVM: 38 tests, 266 assertions; node: 51 tests, 317 assertions; 0 failures. |

`bundle.macOS.minimumSystemVersion` changes `MACOSX_DEPLOYMENT_TARGET`, so the first build after
setting it recompiled the Rust crates (about a minute, cached after that).

### Rebuilt after the final fix wave

Date: 2026-12-03, same machine, same identity and command, after the final review's fixes.

| Check | Result | How it was checked |
|---|---|---|
| `npm test` | **Pass** | JVM: 39 tests, 281 assertions; node: 52 tests, 332 assertions; 0 failures, 0 compiler warnings. |
| Dev scripted checks | **Pass** | `npm run web`, then `node dev/play.mjs` (59 checks) and `node dev/polish.mjs` (59 checks, including the new 2b: `n` has `defaultPrevented` true, `x` and Cmd+N false, a repeating `u` undoes nothing). |
| `npm run build:web` | **Pass** | `find dist -type f`: `index.html`, `css/app.css`, `js/shared.js`, `js/main.js`, `js/worker.js`; no `manifest.edn`, no `cljs-runtime`. |
| Release scripted checks | **Pass** | `dist/` served by `python3 -m http.server 8391`; `URL=http://127.0.0.1:8391 node dev/play.mjs` (59 checks) and `node dev/polish.mjs` (45 checks; section 1, the flip delays, skipped: it needs the dev preload's `window.desdemona`). |
| Signed build | **Pass** | `PATH="/usr/bin:$PATH" APPLE_SIGNING_IDENTITY="$ID" npm run build`: exit 0 in about 30 s, `Desdemona.app (10.04 MiB)`, Tauri's `Warn skipping app notarization ...` line; `bundle/` holds only `macos/Desdemona.app`. |
| `codesign` | **Pass** | `--verify --deep --strict -v`: `valid on disk`, `satisfies its Designated Requirement`; `-d --verbose=2`: `flags=0x10000(runtime)`, `Authority=Developer ID Application: Jonathan Huston (<team>)`, a `Timestamp`. |
| Launch | **Pass by program; not yet checked by eye** | `open`; after 5 s `pgrep` found `.../Desdemona.app/Contents/MacOS/Desdemona`; `osascript -e 'quit app "Desdemona"'` left no process. |
| "Othello" | **Pass** | `grep -ril othello` over the `.app` and `dist/`; `git grep -n -i othello -- src public src-tauri package.json`: nothing. |

## Checked by eye

**Jonathan went through this list in the signed app on 3 December 2026: "everything looks good,
checklist complete."** It is kept as the list to repeat after any change to the window, the menu,
the animation or the packaging. One thing was left as it is: a key held down (N, U, L) repeats
without being cancelled, so it may make the alert sound while held; the fix is one line in
`main/key-event` if it ever annoys.

**Answered by Jonathan on 3 December 2026** (the questions that stood here): Dark's text is now a
lighter shade of its stone (`--dark-text`, `#a26844`, about 4.6:1 on black where the stone colour
was 2.8:1); with Show Legal Moves off a legal square shows no pointer and no hover highlight; and
the icon stays as drawn. All three are checked in WebKit by `dev/polish.mjs` section 6 and visible
in the retaken screenshots. They still want a look in the real window like everything below.

In this order:

1. **The icon.** `src-tauri/icons/icon.png`, then the signed app in Finder and in the Dock
   (`open src-tauri/target/release/bundle/macos/Desdemona.app`): a Dark and a Light stone on a
   dark rounded tile, the right size beside other apps' icons, still two stones at the smallest
   Finder size.
2. **`npm run dev`.** The window opens dark with no white flash, 720 x 860, titled Desdemona.
   What the process and the first menu's About item are called now that `mainBinaryName` is set
   (it was `app` before; `npm run dev` has not been run since).
3. **Play** (in `npm run dev`): stones turn smoothly and in sequence, nearest first; a new stone
   grows in; nothing jumps or flashes on New Game or Undo (on Undo the stones turn back at once);
   the window stays responsive while Light thinks on Hard; a pass shows its notice for two
   seconds and is then played.
4. **The menu bar:** **Desdemona** (About Desdemona, Hide Desdemona, Hide Others, Show All, Quit
   Desdemona), **Game** (New Game ⌘N, Undo ⌘Z, Dark ▸ Human/Computer, Light ▸ Human/Computer,
   Level ▸ Easy/Medium/Hard, Show Legal Moves ⌘L), **Window** (Minimize, Close Window). No Edit
   or Help menu. Every item works and its check mark follows the buttons both ways; choosing the
   item already checked leaves it checked; Undo is greyed out exactly when the Undo button is.
5. **Keys:** ⌘N, ⌘Z, ⌘L, and plain N, U, L; ⌘Q quits. Plain N, U and L make **no alert sound**
   (the page now cancels them; before the final fix wave it did not, and the Mac window would
   probably have beeped).
6. **The signed app** (`src-tauri/target/release/bundle/macos/Desdemona.app`): the same look and
   menus; About Desdemona shows the icon, version 0.1.0 and `© 2026 Jonathan Huston`; settings
   (who plays each side, the level, Show Legal Moves) survive quitting and reopening, the game in
   progress does not. Right-click the board: does WebKit's own context menu (with Reload)
   appear? If it does, it can be removed with a `contextmenu` listener in `main`. Then a
   Computer v Computer game on Hard, left running for a minute with the window minimised or
   hidden: when it is shown again, no "The computer failed to move" (the 6 s watchdog is a timer
   on the page racing a worker the system may throttle; it could not be tested from here).
7. **After notarising and the dmg** (README, Releasing; done on 3 December 2026, see "Released" below): `spctl` accepts both; the
   dmg opens by double-click and shows Desdemona beside an Applications link; the app copied
   from it opens with no Gatekeeper warning and plays a full game.

The earlier lists ("For Jonathan to check by eye" under Task 1 and Task 6) are folded into this
one; Task 1's `hello` page no longer exists.

## Released: 0.1.0, 3 December 2026 (Task 7, Steps 3 to 5)

Done by hand with the commands in the README's Releasing section, on Jonathan's go-ahead, from
commit `6ba7f5a` (the signed build of 02:02 that he had checked). The notary credentials were the
stored keychain profile `clechecs-notary`; nothing secret was typed or written anywhere.

| Step | Result | How it was checked |
|---|---|---|
| Notarise the app | **Accepted** | `ditto -c -k --keepParent Desdemona.app Desdemona.zip` (3.0 MB), `xcrun notarytool submit ... --wait` → `status: Accepted` in under a minute |
| Staple the app | **Pass** | `xcrun stapler staple` → "The staple and validate action worked!"; `spctl -a -vv Desdemona.app` → `accepted`, `source=Notarized Developer ID` (it was `rejected`, `Unnotarized Developer ID` before) |
| Disk image | **Pass** | Stapled app copied with `ditto` beside a link to `/Applications`; `hdiutil create -volname Desdemona ... -format UDZO`; `codesign --sign <identity> --timestamp`; `codesign --verify -v` → valid |
| Notarise and staple the image | **Accepted** | `notarytool submit` → `status: Accepted`; `stapler staple` and `stapler validate` worked; `spctl -a -t open --context context:primary-signature -vv` → `accepted`, `source=Notarized Developer ID` |
| The app inside the image | **Pass** | Mounted read-only: `Desdemona.app` and `Applications -> /Applications`; `spctl -a -vv` on the app inside → `accepted`, `Notarized Developer ID`; `stapler validate` and `codesign --verify --deep --strict` pass |

The image is `release/Desdemona-0.1.0.dmg` (3.4 MB, arm64, macOS 13.1 or later), kept out of git by
the ignore rules. It was published on 3 December 2026, on Jonathan's go-ahead, as the GitHub
release `v0.1.0` (<https://github.com/jonathanhuston/desdemona/releases/tag/v0.1.0>); the file
downloaded back from the public link has the same SHA-256 as the local one
(`06be2a1b…496cf`). The tag is on `31f479f`, which differs from the built commit only in
documents, the licence and config. Not checked: opening it on a second
Mac, which is the only way to see the first-launch Gatekeeper dialog a downloader would get.

Worth knowing for next time: the app must be stapled *before* it is copied into the image (the
image then carries a stapled app, so it opens offline), and `stapler` changes the app in place,
so a later `npm run build` replaces it with an unstapled one.

## Linux trial: Fedora, 3 December 2026

Jonathan built and installed the app on his ThinkPad (Fedora 45, GNOME) from a fresh clone of
`origin/main` at `047e05b`, with no change to the code. He worked from a walkthrough written in a
planning chat, not from this repository, and reported the results in his own words. No command
output was passed on, so this records what he saw, not logs. Tool versions were not noted.

### What was run

System libraries, from Tauri's prerequisites page for Fedora:

```sh
sudo dnf install webkit2gtk4.1-devel openssl-devel curl wget file \
  libappindicator-gtk3-devel librsvg2-devel libxdo-devel
sudo dnf group install "c-development"
```

Then Rust through rustup, `nodejs`, `npm` and a JDK from `dnf`, the Clojure CLI from its Linux
installer script, and:

```sh
git clone https://github.com/jonathanhuston/desdemona.git
cd desdemona
npm install
npm test
npm run dev
npx tauri build --bundles rpm
sudo dnf install src-tauri/target/release/bundle/rpm/*.rpm
```

### Results

| Check | Result | What Jonathan reported |
|---|---|---|
| `npm test` | **Pass** | Confirmed when asked. |
| Setup through `npm run dev` | **Pass** | "that all looks great". |
| RPM built and installed | **Pass** | The installed app runs. |
| Menu | **Pass, with one flaw** | "looked fine, like a regular GNOME app". Hide, Hide Others and Show All are shown greyed out. |
| Saved settings | **Pass** | The installed app remembers its settings between launches. |

### What this means

- The same source runs on Linux: `isTauri()`, the worker, the menu built from JavaScript and
  `localStorage` all carried over without change.
- **`npm run build` is Mac-only.** It passes `--bundles app`, and `bundle.targets` in
  `tauri.conf.json` is `["app"]`. On Linux the package was made by naming the format on the
  command line. Expected from reading Tauri's bundler, not observed: `npm run build` on Linux
  compiles the binary and then skips the `app` format, leaving no package.
- **The menu is laid out for the Mac.** `menu.cljs` always builds an app menu with Hide, Hide
  Others and Show All, which mean nothing off the Mac. For a Linux or Windows build worth
  publishing, build the menu by platform: those three items on macOS only, and About and Quit
  placed where the platform expects them. Worth doing from the start in any later Tauri app.

### Not checked on Linux

How the flip animation and the colours look under WebKitGTK, the fonts, the plain keys and the
Ctrl shortcuts, Undo, the About item, a full game against the computer at each level, whether
the session was Wayland or X11, and the AppImage and deb formats. Windows has not been tried.
