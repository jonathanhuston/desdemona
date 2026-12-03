# Desdemona: an Othello-style game in Tauri 2 and ClojureScript (design)

2026-12-02

## Intent

An experiment: build a real Mac app with Tauri 2 as the shell and ClojureScript as the whole
interface, to see how well the two go together. The game is the one Jonathan has written before
(`../othello/othello.red`), so the new part is the stack, not the rules.

## Goals

- A playable game as a Mac app: a window opened by double-clicking, human against computer.
- ClojureScript wherever there is a choice. Rust stays at what `tauri init` generates.
- Standard rules now, with everything that could vary behind a small rules interface so a variant
  of Jonathan's own can be added later without touching the view or the shell.
- Dark mode: a dark page and board, stones in the two Cordoba colours.
- Beyond `othello.red`: legal moves shown, undo, strength levels, stones that turn over.
- A signed, notarised `Desdemona.app`.

## Non-goals

- A rules variant. None is designed yet; do not invent one.
- Windows or Linux builds, a universal binary, an App Store build.
- Saving the game in progress, remembering the window size, redo, a move list.
- Sound, online play, an opening book, a stronger search than `othello.red`'s.
- Publishing: no GitHub remote, no release, until Jonathan asks.

## Anti-goals

- Rust doing the work. Before adding a Rust command, check whether the web side or an official
  plugin covers it. The only Rust addition allowed without asking is the store plugin, and only if
  `localStorage` proves not to persist.
- A window that freezes while the computer thinks.
- A page that only works inside Tauri. Everything but the Tauri calls must run at the dev URL in
  an ordinary browser.
- Dev output in the shipped bundle.
- The name "Othello" anywhere in the app. It is a trademark; the app is Desdemona.

## Constraints

- Versions checked on 2 December 2026: Tauri, `@tauri-apps/cli` and `@tauri-apps/api` 2.13.0
  (needs Rust 1.92); shadow-cljs 3.5.15 (ClojureScript 1.12.145, Java 21 or later); Replicant
  `no.cjohansen/replicant 2026.07.1` (source now at codeberg.org/cjohansen/replicant).
- The Mac: macOS 27.2 arm64, Node 26.13, npm 11.20, Clojure CLI 1.12.7, OpenJDK 27, Xcode. Rust
  was 1.74 with an Intel host; Jonathan approved `rustup default stable-aarch64-apple-darwin`.
- Tauri 2 names only: `devUrl`, `frontendDist`, `@tauri-apps/api/core`, capabilities files.
- The Mac window is WebKit. Check layout and animation in WebKit, not only Chromium.
- ClojureScript numbers are doubles and bit operations are 32-bit: no 64-bit bitboards.
- Tauri signs with `APPLE_SIGNING_IDENTITY` but cannot notarise from a stored `notarytool`
  profile. With an identity and no Apple ID variables it signs and skips notarising. `APPLE_ID`
  and `APPLE_PASSWORD` must not be set in the environment during the build.
- No credentials in the repository.

## Approaches considered

1. **Replicant, search in a Web Worker (chosen).** The view is a pure function from state to
   hiccup and event handlers are data, which matches `clechecs.ui.logic`. The search runs off the
   main thread, so the window, the flip animation and the status line stay live for the full
   second. Costs a second shadow-cljs module and EDN messages between page and worker.
2. **Replicant, search on the main thread.** One script and no messages, but the window freezes
   while each depth runs, which is an anti-goal.
3. **UIx or Reagent 2, search in a Web Worker.** React 19 and its ecosystem, but handlers are
   functions, there is a React dependency, and nothing here needs it.

Jonathan picked the first.

## Design

### Behaviour

- Sides are **Dark** and **Light** (`:dark`, `:light`). Dark moves first.
- The board is a vector of 64 cells, index = row * 8 + column, row 0 at the top. Opening as in
  `othello.red`, with Dark as its first mover: Dark on 28 and 35, Light on 27 and 36.
- A move must flip at least one stone. A side with no move passes. The game ends when neither
  side can move. Most stones wins; equal counts are a tie.
- Each side is Human or Computer. Default: Dark Human, Light Computer. Both Computer is allowed.
- Status line, in the colour of the side it names (for Dark, the lighter text shade given
  under Look):
  - `Dark's turn` / `Light's turn` (a human to move)
  - `Dark is thinking...` (a computer to move)
  - `Dark has no move and must pass`
  - `Dark wins 34 to 30` / `Light wins 40 to 24` (winner's count first)
  - `It's a tie, 32 all` (in the text colour)
  - `The computer failed to move. Light is now Human.`
- Counts read `Dark: 2` and `Light: 2`.
- A pass notice stays for 2.0 s, then the pass is played automatically, for a human or a
  computer, with no click and no search. If neither side can move the result shows at once.
- A computer move appears no sooner than 0.8 s after it was asked for.
- Legal moves: a faint dot on each square the human to move may play. Switchable; default on.
  With the dots off nothing marks a legal square, neither pointer nor hover highlight; it still
  takes a click.
- Undo: back to the most recent earlier position in which a human had a real move (not a pass).
  It cancels a running search. It does nothing when there is no such position or when both sides
  are Computer. There is no redo.
- Strength, one setting for both sides: Easy (depth 2), Medium (depth 4), Hard (deepen for
  1.0 s). Default Hard.
- Remembered between launches: who plays each side, the level, show-legal-moves.
- New Game restarts at any time and cancels a running search.
- There is no Quit button. Cmd+Q comes from the app menu.

### Look

| Thing | Colour |
|---|---|
| Light stone, `--cordoba-light` | `#e0c299` (Swift 0.88, 0.76, 0.60) |
| Dark stone, `--cordoba-dark` | `#87421f` (Swift 0.53, 0.26, 0.12) |
| Dark's name in text, `--dark-text` | `#a26844`: the Dark stone mixed 30% towards the Light, about 4.6:1 on the page (the stone colour itself is 2.8:1) |
| Page | `#000000` |
| Squares | `#262626` |
| Buttons | `#3c3c3c` |
| Text | `#e6e6e6` |

Window 720 x 860, resizable, minimum 480 x 600, title `Desdemona`, dark theme, black background
colour so there is no white flash. The board is square and scales to fit, with 2 px gaps between
squares; a stone is a disc 80% of its square.

```
  ● Dark: 2                Light: 2 ○
  ┌──┬──┬──┬──┬──┬──┬──┬──┐
  │  │  │  │  │  │  │  │  │
  │  │  │  │ ○│ ●│  │  │  │
  │  │  │  │ ●│ ○│  │  │  │
  └──┴──┴──┴──┴──┴──┴──┴──┘
            Dark's turn
  [Dark: Human] [Light: Computer] [Level: Hard]
  [Undo]                         [New Game]
```

The Dark stone is close in brightness to the squares (about 2:1), so every stone has a thin
lighter rim and a soft highlight. If Dark stones still sink into the board in the first
screenshots, alternatives for the square colour go back to Jonathan; the stone colours stay.

A stone is a two-faced disc, one face per colour, turned with `rotateY`. Each flip is delayed by
its distance from the stone just placed. A new stone scales in. The last stone placed carries a
small marker. A new game replaces the stones instead of turning them.

### Files

- `src/desdemona/rules.cljc`: the `Rules` protocol and the `standard` implementation. Pure.
- `src/desdemona/search.cljc`: the computer's choice of move. Pure; uses only `Rules`, the
  position's `:to-move`, and an evaluator chosen by rules id.
- `src/desdemona/logic.cljc`: one pure function from a state and an event to a new state and a
  list of effects, plus the pure helpers the view and menu read.
- `src/desdemona/view.cljs`: a pure function from state to hiccup.
- `src/desdemona/main.cljs`: the only impure part of the page. State atom, render, dispatch,
  effects, keys, native menu, the worker's lifetime.
- `src/desdemona/worker.cljs`: the Web Worker. Runs one search per request.
- `test/desdemona/*_test.cljc`: run on the JVM and under node. `view_test.cljs` runs under node.
- `dev/desdemona/dev.cljs`, `dev/shots.mjs`, `dev/desdemona/bench.cljc`: scripted states,
  screenshots, search speed.
- `public/index.html`, `public/css/app.css`. `src-tauri/` as generated.

### rules

A position is plain data, `{:board [64 cells] :to-move side}`, a cell being `:dark`, `:light` or
`nil`. Logic and view may read it. The protocol:

| Function | Returns |
|---|---|
| `(start rules)` | the opening position |
| `(legal-moves rules pos)` | cell indices in ascending order; `[:pass]` when the side to move has none but the opponent has; `[]` when the game is over |
| `(play rules pos move)` | the position after `move` (a cell or `:pass`), opponent to move; `nil` if illegal |
| `(over? rules pos)` | true when neither side can move |
| `(score rules pos)` | `{:dark n :light n}` |

A pass is an explicit move so that search and logic treat it like any other. `by-id` maps
`:standard` to the implementation, so a position and a rules id can cross to the worker as EDN.

### search

Negamax with alpha-beta, deepened one ply at a time, after `othello.red`. Standard evaluator:
its `WEIGHTS` table summed for the side to move minus the opponent; with 12 or fewer empty
squares, the stone difference; a finished game is 1000 times the stone difference. Rules without
an evaluator get the stone difference. Moves are tried highest weight first, with the previous
depth's best move first. A pass costs no ply. The time limit is a `stop?` function supplied by
the caller and checked at every node; when it fires the search unwinds and the last completed
depth stands. Depth 1 is never interrupted, so there is always an answer.

### logic

State guards: `:search-id` rises on every search request and every cancel; `:turn-id` rises
whenever the position is replaced (a move, a pass, undo, New Game); `:game-id` rises on New Game
and is part of each stone's Replicant key. A reply or timer carrying an old id is ignored. A
current reply naming an illegal move is treated as a failed search. On a failed search that side
becomes Human, the change is saved, and the status says so until the next move.

Timers are effects (`[:after ms event]`), so logic stays pure and the tests drive time by hand.

### main and worker

One worker, created on first use. Cancelling terminates it; the next request makes a new one.
Requests and replies are EDN strings. The worker starts its clock when the request arrives. Main
holds a reply back until 0.8 s after the request, reports a worker error as a failed search, and
gives up 5 s after the budget if nothing comes back.

Preferences are EDN in `localStorage` under `desdemona.prefs`. Anything unreadable or out of range
falls back to the default for that setting.

The native menu is built from JavaScript once, only when `isTauri()` is true: the app menu
(About, Hide, Quit), Game (New Game Cmd+N, Undo Cmd+Z, Dark and Light as Human or Computer,
Level, Show Legal Moves), and Window. After each event main compares `(menu-state state)` with
what it last showed and updates checks and enabled states if it differs. Plain keys N, U and L
(no modifier) do New Game, Undo and Show Legal Moves in the browser and the app.

### Build

- `deps.edn` holds the source paths and Replicant; alias `:cljs` adds shadow-cljs, `dev` and
  `test`; alias `:test` adds `test` and the cognitect test runner for the JVM.
- `shadow-cljs.edn` takes its classpath from `deps.edn` (`:deps {:aliases [:cljs]}`), serves
  `public/` on port 8280, and has two builds: `:app` (browser; modules `shared`, `main`, and
  `worker` as a web worker) and `:test` (node).
- Dev output goes to `public/js`. Release goes to a clean `dist/`: `npm run build:web` empties
  it, copies `index.html` and `css/`, and runs `shadow-cljs release app` with the output
  directory overridden to `dist/js`.
- `tauri.conf.json`: `devUrl` `http://localhost:8280`, `frontendDist` `../dist`,
  `beforeDevCommand` `npx shadow-cljs watch app`, `beforeBuildCommand` `npm run build:web`,
  identifier `com.jonathanhuston.desdemona`.
- Packaging: `tauri build --bundles app`, signed. Notarise and staple the app by hand with the
  `clechecs-notary` profile, then make, sign, notarise and staple a dmg by hand, because Tauri's
  own dmg step rebuilds the app and would discard the staple.

### Tests

Rules, search and logic are tested as plain functions, on the JVM (`clojure -Srepro -M:test`)
and under node (`npx shadow-cljs compile test`), both at every milestone. The interface is
checked from screenshots of scripted positions taken in WebKit. The native window and the
packaged app cannot be seen by Claude: Jonathan checks those, told exactly what to look for.

## Left to the builder

- Sizes, spacing, type, the rim and highlight on stones, the timing curve of the flip.
- The board representation inside `standard`, if the benchmark shows the plain vector is slow.
- How scripted states reach the page for screenshots.
- The icon artwork, until Jonathan supplies or rejects one.

## Calls made by Claude, not yet confirmed by Jonathan

- Sides are named Dark and Light, and Dark moves first (in `othello.red` the lighter side did).
- Easy is depth 2, Medium depth 4, Hard one second; default Hard; one level for both sides.
- Undo goes to the last human decision; no redo.
- No Quit button.
- A failed search turns that side into a Human player.
- The game in progress and the window size are not remembered.
- arm64 only.
- The menu is synced by comparing `menu-state`, not by an effect.
- Git on `main`, local commits per task, no remote.
- The native menu lives in `menu.cljs`, a second impure namespace beside `main`.
- A third shadow-cljs build, `:bench`, exists for measuring the search.
- `dev/play.mjs` and `dev/polish.mjs` are scripted WebKit checks outside `npm test`.
- The flip stagger is capped at six steps, so a move's animation ends within 760 ms.
- The app requires macOS 13.1 or later.
- The search stops deepening once a position is solved.

## Confirmed by Jonathan, 3 December 2026

- Dark's text (its count and the status lines that name it) is a little lighter than its stone.
- With Show Legal Moves off, the hover and pointer hints are hidden too.
- The icon drawn by Claude (a Dark and a Light disc on a dark tile) stays.
