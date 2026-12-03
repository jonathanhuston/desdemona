# Desdemona

A board game of Dark and Light stones for the Mac (Othello-style rules), human against computer,
built to try Tauri 2 with ClojureScript. The interface is ClojureScript compiled by shadow-cljs and
rendered with Replicant; Tauri 2 is only the window, the native menu and the bundle. The design is
`docs/superpowers/specs/2026-12-02-desdemona-design.md`; what was learned on the way is
`docs/risk-check.md`; the original handoff is `docs/handoff-2026-12-02.md`.

## Commands

```sh
npm install
npm run web          # shadow-cljs watch; the page at http://localhost:8280 in any browser
npm run dev          # tauri dev: the real window, same watch build, hot reload
npm test             # JVM tests (clojure -Srepro -M:test), then the same tests under node
npm run build:web    # release ClojureScript into a clean dist/
npm run build        # build:web, then tauri build --bundles app → src-tauri/target/release/bundle/macos/Desdemona.app
npm run shots        # screenshots of scripted states into docs/screenshots/ (needs npm run web)
```

Scripted checks, in WebKit through Playwright, against `npm run web` (or `URL=` a server of `dist/`):

- `node dev/play.mjs`: plays the page by clicking, against the real search (games at each level, undo and New Game mid-search, broken workers)
  (`node dev/play.mjs bench` times the search in the page's worker).
- `node dev/polish.mjs`: flip delays, which stone face shows, keys, saved settings.
- Search speed: `clojure -Srepro -Sdeps '{:paths ["src" "dev" "test"]}' -M -m desdemona.bench`
  (JVM), `npx shadow-cljs release bench && node out/bench.js` (node).

None of these is part of `npm test`.

## Layout

- `src/desdemona/rules.cljc`: the `Rules` protocol, the `standard` rules, `by-id`. Pure.
- `src/desdemona/search.cljc`: negamax with alpha-beta and iterative deepening; sees only `Rules`. Pure.
- `src/desdemona/logic.cljc`: `(step state event)` → `[state effects]`, plus prefs and `menu-state`. Pure.
- `src/desdemona/view.cljs`: state → hiccup for Replicant; handlers are event maps.
- `src/desdemona/main.cljs`: the state atom, render, dispatch, effects, keys, the worker, saved prefs.
- `src/desdemona/menu.cljs`: the native menu, built from JavaScript inside Tauri only.
- `src/desdemona/worker.cljs`: the Web Worker; one search per EDN request.
- `test/desdemona/`: `*_test.cljc` run on the JVM and under node; `view_test.cljs` under node;
  `boards.cljc` builds positions from rows of `D`, `L` and `.`.
- `dev/`: `desdemona/dev.cljs` (dev preload: `window.desdemona.load` and `.dispatch`),
  `desdemona/bench.cljc`, and the Playwright scripts `shots.mjs`, `play.mjs`, `polish.mjs`.
- `public/`: `index.html`, `css/app.css`; dev output lands in `public/js/` (ignored).
- `src-tauri/`: as `tauri init` generated it, plus `app-icon.svg` (source of `icons/`, made with
  `npx tauri icon src-tauri/app-icon.svg`; delete the `android/` and `ios/` folders it also writes).
- `docs/`: the design and plan (`superpowers/`), the risk check, screenshots, the old handoff.

## Conventions

- `rules`, `search` and `logic` are `.cljc`, pure, and tested on both the JVM and node. Run
  `npm test` (both) before every commit.
- `logic/step` returns `[state effects]`. Time is an effect (`[:after ms event]`); stale replies
  and timers are dropped by `:search-id`, `:turn-id` and `:game-id`.
- `main` and `menu` are the only impure namespaces. `view` stays a pure function of the state.
- Every Tauri call sits behind `isTauri()`: the page must keep working in an ordinary browser.
- No Rust beyond what `tauri init` generated. Do not edit `src-tauri/src/`; check the web side or
  an official plugin first. `core:default` has covered everything so far.
- A rules variant on the 8 x 8 board touches three places: a second `Rules` implementation
  registered in `rules/by-id`, an evaluator for it in `search/evaluator` (anything else gets the
  stone difference), and its id in `logic/default-rules-id`. The view and the shell do not change.
  "Most stones wins" lives in `logic/status` and `search`, not in `Rules`, so a variant with a
  different winning condition needs more than a `Rules` implementation.
- The word "Othello" stays out of the app: code, `public/`, `dist/`, the bundle, icon file names.
- Git on `main`; `origin` is the public <https://github.com/jonathanhuston/desdemona>. Pushing
  and publishing a release are Jonathan's call each time: prepare, then ask. Commit messages end
  with a `Co-Authored-By:` trailer.
- The repository is public: no credentials, team identifier, certificate hash or home-directory
  paths in any committed file. In public descriptions the game is "Reversi".

## Gotchas met so far

- **rustup is an x86_64 binary on this Mac.** It needed
  `rustup default stable-aarch64-apple-darwin --force-non-host`; the toolchain is native arm64 and
  the "not running natively" warning is harmless.
- **`~/.clojure/deps.edn` leaks into shadow-cljs.** Its launcher runs `clojure -M:cljs` without
  `-Srepro`, so figwheel, cljs-devtools and friends join the classpath and the dev page logs
  `Installing CLJS DevTools`. Harmless and absent from release. The JVM tests use `-Srepro`.
- **No `shadow-cljs cljs-eval` CLI.** To evaluate inside the running Tauri web view, with
  `npm run dev` running and no browser tab on port 8280:
  `npx shadow-cljs clj-eval '(shadow.cljs.devtools.api/cljs-eval :app "<cljs>" {})'`.
- **`:autorun` loses the exit code** of the node test run, so `:test` has none and `npm test`
  runs `node out/node-tests.js` itself.
- **`.gitignore`'s `Icon?`** (for the macOS `Icon\r` file) also matches `src-tauri/icons/`
  because `core.ignorecase` is true; `!src-tauri/icons/` after it keeps the icons tracked.
- **Playwright's `page.screenshot` in WebKit ignores `backface-visibility`**, so every stone
  shows its Light face. `dev/shots.mjs` saves screencast frames instead and `dev/polish.mjs`
  checks faces with `elementFromPoint`. Do not go back to `page.screenshot` for stones.
- **The stylesheet uses `color-mix`**, which needs WebKit 16.2, so the bundle's minimum macOS is
  13.1 (`bundle.macOS.minimumSystemVersion`).
- **The packaged app's localStorage** is in `~/Library/WebKit/com.jonathanhuston.desdemona/`;
  see the risk check for reading it with `sqlite3`. It persists, so no store plugin.
- **Signing without notarising.** `APPLE_SIGNING_IDENTITY` (value from
  `security find-identity -v -p codesigning`) makes `npm run build` sign with the hardened
  runtime. Tauri can only notarise from `APPLE_ID`/`APPLE_PASSWORD` or `APPLE_API_*`, not from a
  stored `notarytool` profile, so none of those may be set: it then skips notarising. Notarise
  and staple by hand with the `clechecs-notary` profile (README, Releasing). The dmg is made by
  hand too, because Tauri's dmg step rebuilds the app and would throw the staple away.
- **Anaconda's `xattr` shadows `/usr/bin/xattr` on this Mac** and has no `-r`. A signed build
  runs `xattr -cr` on the bundle first and fails with `option -r not recognized`; put
  `/usr/bin` first for that command: `PATH="/usr/bin:$PATH" APPLE_SIGNING_IDENTITY=... npm run build`.
  An unsigned build skips that step, so it never showed before signing.
- **The executable is `Contents/MacOS/Desdemona`** (`mainBinaryName` in `tauri.conf.json`); the
  Cargo package is still `app` and `tauri build` renames its binary. In `tauri dev` the process
  was called `app` before `mainBinaryName` was set (why `menu.cljs` names its About, Hide and
  Quit items); it has not been re-checked since. Match processes on `Desdemona.app` or
  `Desdemona`, not on `app`.
- **The native window and the packaged app cannot be seen from here.** Check what a program can,
  then ask Jonathan to look, saying exactly what to look for.
