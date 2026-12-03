# Desdemona risk check (Task 1)

Date: 2026-12-02. Machine: macOS 27.2 arm64, Xcode installed, Node 26.13.1, npm 11.20,
Clojure CLI 1.12.7, OpenJDK 27. Versions installed: rustup 1.29.3 (still an x86_64 binary,
see notes), rustc / cargo 1.100.1 with `host: aarch64-apple-darwin`, `@tauri-apps/cli`,
`@tauri-apps/api` and the `tauri` crate 2.13.0, `tauri-build` 2.8.0, `tauri-plugin-log` 2.10.2,
shadow-cljs 3.5.15 (ClojureScript 1.12.145, Closure Compiler v20261021),
`no.cjohansen/replicant` 2026.07.1, Playwright 1.65.2 with its WebKit.

The page tested here is a throwaway (`hello`, `tauri:`, `worker:`, `launches:`, `menu:`);
`src/desdemona/main.cljs` and `worker.cljs` are replaced in the next task.

## Results

| Check | Result | How it was checked |
|---|---|---|
| Step 1. Rust | **Pass** | `cargo -V` → `cargo 1.100.1`; `rustc -vV` → `host: aarch64-apple-darwin`, binary is Mach-O arm64. Needed `--force-non-host` (see notes). |
| G1. `npm run web`, page in WebKit | **Pass** | `npm run shots` (Playwright WebKit, `dev/shots.mjs`) printed `hello` / `tauri: no` / `worker: pong` / `launches: 1`; `docs/screenshots/scaffold.png` read and shows that text, light grey on black. |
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

## For Jonathan to check by eye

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
  `lib.rs` (as generated) adds `tauri-plugin-log` in debug builds only.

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
- `dist/js/manifest.edn` (2.6 KB) ships in the bundle; harmless.

### Git

- The `.gitignore` line `Icon?` (for the macOS `Icon\r` file) also matched `src-tauri/icons/`
  because `core.ignorecase` is true here, so the generated icons were silently left out of the
  first commit and a fresh clone could not `tauri build`. Fixed with `!src-tauri/icons/` after it.
