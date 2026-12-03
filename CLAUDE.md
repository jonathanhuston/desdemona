# Desdemona

An Othello-style board game for the Mac, built with Tauri 2 and ClojureScript.

This file is a handoff from a planning chat on 2 December 2026. Nothing in it has been run: when
it was written, this folder held only this file. Treat the setup details as a sketch to check
against current documentation, not as tested instructions.

Once the project is scaffolded, cut this file down to what stays true (commands, layout,
conventions, gotchas) and move the rest into `docs/`.

## What Jonathan wants

- A playable game as a real Mac app: a window you open by double-clicking, human against computer.
- The reason for the project is to try the Tauri + ClojureScript combination. Where there is a
  choice, write ClojureScript. Keep Rust to the minimum Tauri needs.
- He writes Clojure and has built several board games (see "Reference code" below). Tauri is new
  to him.

## The rules are not final

Jonathan may want a rules variant of his own, but has not worked one out yet. Do not wait for it
and do not invent one. Build standard rules first: 8x8 board, the usual four-stone opening, a move
must flip at least one stone, a player with no move passes, the game ends when neither can move,
most stones wins.

Keep everything that could vary in the `rules` namespace and behind a small interface (starting
position, legal moves, the result of a move, when the game ends, the score), so a variant can be
added later as data or as a second implementation without touching the view or the shell. The
search should rely only on that interface. Its evaluation will need rethinking for any variant.

Ask him at the start whether he has decided anything since this was written.

His other projects in this folder went brainstorm, then written spec, then plan, before any code
(see `../jankwins/docs/superpowers/`). Do the same here.

## Stack

Decided:

| Layer | Choice |
|---|---|
| Shell | Tauri 2 (2.12 was current in late 2026) |
| Interface language | ClojureScript, compiled by shadow-cljs |
| Rust | Only what `tauri init` generates, plus official plugins if needed |
| App identity | name `Desdemona`, identifier `com.jonathanhuston.desdemona` |

Recommended, open to change:

- **Replicant for rendering.** It turns hiccup into DOM with no React and no dependencies, and
  event handlers are data. That fits the way his other games are written: state in, view out,
  everything testable as plain functions. If he would rather have the React ecosystem, the current
  choices are UIx or Reagent 2 (which supports React 19).
- **The board as plain DOM and CSS** (a grid of cells, stones as elements). A stone turning over
  is a natural CSS transform. No canvas unless something needs it.
- **No Vite.** shadow-cljs does the bundling and serves the dev page itself.
- **npm** as the package manager, unless he has a preference.

Do not rely on memory for versions or APIs of Tauri, shadow-cljs or Replicant. Look them up.

## Architecture

Follow the shape of `clechecs.ui.logic` and `jankwins.ui`:

- `rules` (`.cljc`): board, legal moves, flipping, passing, end of game, score. Pure.
- `search` (`.cljc`): the computer opponent. Pure, and bounded by depth or time.
- `logic` (`.cljc`): one pure function from a state and an event to a new state and a list of
  effects (start the computer's move, save preferences, and so on).
- `view` (`.cljs`): a pure function from state to hiccup.
- `main` (`.cljs`): the only impure part. Holds the state atom, renders, dispatches events,
  carries out effects, and makes any Tauri calls.

Because the first three are `.cljc`, their tests can run on the JVM with `clojure.test`, which is
fast and familiar to him. The shipped code is the JavaScript build, so also run the same tests
under shadow-cljs's node test target before calling a milestone done.

Rust should have almost nothing to do. A board game needs a window, perhaps menus, and saved
settings. Expect `src-tauri/src/lib.rs` to stay close to what `tauri init` writes. Before adding a
Rust command, check whether the web side or an official plugin already covers it.

## Setup sketch

Prerequisites on the Mac: a JDK (he has OpenJDK 27) and the Clojure CLI are installed. Node and
Rust (via rustup) were not checked: run `node -v` and `cargo -V` first. Xcode's command line tools
are needed for the Rust build.

1. `git init`, `npm init`, add `shadow-cljs` and `@tauri-apps/cli` as dev dependencies and
   `@tauri-apps/api` as a dependency.
2. `shadow-cljs.edn` with one `:browser` build, `:dev-http` serving a `public/` folder that holds
   `index.html`, and source paths from `deps.edn` (`:deps true`) so the JVM tests share them.
3. `npx tauri init` in this folder. It asks for the app name, window title, where the built web
   assets are, the dev server URL, and the dev and build commands. Point the dev URL at
   shadow-cljs's `:dev-http` port.
4. The four fields that tie the two halves together live in `src-tauri/tauri.conf.json`:

   ```json
   {
     "build": {
       "beforeDevCommand": "npx shadow-cljs watch app",
       "beforeBuildCommand": "npx shadow-cljs release app",
       "devUrl": "http://localhost:8280",
       "frontendDist": "../public"
     }
   }
   ```

5. `npx tauri dev` opens the real window with hot reload. `npx tauri build` makes the `.app` and
   `.dmg`.

A public example of this combination, with `devUrl` pointing at the shadow-cljs dev server:
<https://github.com/eduinlight/multiplatform-clojure>.

## Gotchas

- **Tauri 1 answers are everywhere and wrong for Tauri 2.** Version 2 uses `devUrl` and
  `frontendDist` (not `devPath`, `distDir`), imports `invoke` from `@tauri-apps/api/core` (not
  `/tauri`), and grants system features through files in `src-tauri/capabilities/` (not an
  `allowlist`). If something looks like the old names, it is the old version.
- **Permissions are explicit.** Each plugin or system feature the window uses has to be granted in
  a capabilities file, or the call fails at run time.
- **Keep the app runnable in an ordinary browser.** Everything except Tauri calls works at the
  shadow-cljs dev URL. Guard Tauri-only calls so the page still loads without them. This is the
  fastest loop and the one you can screenshot.
- **The Mac window is WebKit, not Chromium.** Tauri uses the system web view. Check layout and
  animation in WebKit (Playwright can drive it), not only in Chrome.
- **JavaScript numbers.** ClojureScript integers are doubles and bit operations are 32-bit. Do not
  port a 64-bit bitboard design such as the one in clechecs's engine. A vector of 64 cells is
  plenty for this board.
- **A search on the main thread freezes the window.** Measure first. If a move takes more than a
  few tens of milliseconds, run the search in a Web Worker (shadow-cljs can build a worker module).
- **Do not ship dev output.** A `watch` build leaves a large `cljs-runtime` folder beside the
  compiled script. Make sure the release build goes to a clean folder, or that `frontendDist`
  never contains dev files, and check the size of the finished bundle.
- **First Rust build is slow, and `src-tauri/target/` is large.** Several minutes and gigabytes.
  Add it to `.gitignore` along with `node_modules/`, `.shadow-cljs/` and compiled script output.
- **Saved settings.** `localStorage` may be enough inside the web view. Confirm that it persists
  between launches of the packaged app before relying on it. Otherwise use Tauri's store plugin.
- **Signing.** Jonathan has a Developer ID and has shipped a signed, notarised app from
  `../clechecs`. Tauri signs and notarises through environment variables: see its macOS signing
  guide. Never write credentials into the repository or this file.

## Reference code in the sibling folders

Read these if you have access to `..`:

- `../othello/othello.red`: his 2019 Othello in the Red language. Black against red, running stone
  counts, a "FORCED PASS" notice, a Computer Move button that plays a random legal move, and
  Again and Quit. It shows what he built before and the rules as he wrote them. Its compiled
  binary no longer runs on current macOS, which is part of why this project exists.
- `../connect4/`: Clojure. Minimax with alpha-beta pruning, the model for a stronger opponent.
- `../jankwins/`: Connect4 again, in jank. `src/jankwins/ui.jank` is the state-and-events design
  in its smallest form, with tests.
- `../clechecs/`: chess in Clojure with cljfx. `src/clechecs/ui/logic.clj` is the fullest example
  of the pure state-and-effects design. `docs/risk-check.md` is his habit of writing down what was
  learned the hard way: keep one here too.

## Suggested order of work

1. Agree the rules and scope with him, then write the spec and plan.
2. Scaffold. Get "hello" showing in a browser and in the Tauri window from the same build.
3. Rules, with tests, on the JVM and in JavaScript.
4. A playable board for two people at one machine.
5. The computer opponent: a random legal move first, as in `othello.red`, then a real search.
6. Polish: stones that turn over, the pass notice, counts, new game, keyboard shortcuts, menus.
7. Package: icon, `tauri build`, then signing and notarising.
8. Optional: he also has a Fedora ThinkPad and Windows under Parallels, and Tauri can target
   both. Each platform has to be built on that platform.

## Checking the work

- Rules and logic: tests.
- The interface: load the dev URL in a browser and take screenshots of scripted positions, as the
  `dev/` tools in jankwins and clechecs do.
- The native window and the packaged app: you cannot see these directly. Say so plainly and ask
  Jonathan to check, telling him exactly what to look for.

## Documentation

- Tauri 2: <https://v2.tauri.app>
- shadow-cljs user guide: <https://shadow-cljs.github.io/docs/UsersGuide.html>
- Replicant: <https://replicant.fun>

"Othello" is a registered trademark for the game. The app is called Desdemona; if it is ever
published, check how it may describe itself.
