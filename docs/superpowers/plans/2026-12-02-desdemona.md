# Desdemona Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An Othello-style game, Dark against Light, as a signed Mac app built with Tauri 2 and ClojureScript.

**Architecture:** Pure `.cljc` namespaces hold the rules, the search and a state-and-effects `logic`, tested on the JVM and under node. A Replicant view turns state into hiccup. `main` is the only impure part of the page; the search runs in a Web Worker. Tauri supplies the window and menu with no Rust beyond what `tauri init` writes.

**Tech Stack:** Tauri 2.13.0, shadow-cljs 3.5.15 (ClojureScript 1.12.145), Replicant 2026.07.1, Clojure CLI, npm, `clojure.test`, Playwright WebKit for screenshots.

**Spec:** `docs/superpowers/specs/2026-12-02-desdemona-design.md`

## Global Constraints

- Tauri 2 names only: `devUrl`, `frontendDist`, `@tauri-apps/api/core`, `src-tauri/capabilities/`. Old names mean a Tauri 1 answer.
- No Rust beyond what `tauri init` generates. The one exception, only if gate G5 fails: `tauri-plugin-store`.
- Check Tauri, shadow-cljs and Replicant APIs against their docs, not memory: <https://v2.tauri.app>, <https://shadow-cljs.github.io/docs/UsersGuide.html>, <https://replicant.fun>.
- The page must load and play at `http://localhost:8280` in an ordinary browser. Every Tauri call sits behind `isTauri()` from `@tauri-apps/api/core`.
- `rules`, `search` and `logic` are `.cljc` with no host interop. Tests pass both ways before a task is done: `clojure -Srepro -M:test` and `npx shadow-cljs compile test`.
- Sides are `:dark` and `:light`, shown as `Dark` and `Light`. Dark moves first. Opening: Dark on 28 and 35, Light on 27 and 36. Cell index = row * 8 + column, row 0 at the top.
- Colours: `--cordoba-light: #e0c299`, `--cordoba-dark: #87421f`, page `#000000`, squares `#262626`, buttons `#3c3c3c`, text `#e6e6e6`.
- Timings: pass notice 2000 ms, computer move no sooner than 800 ms after it is asked for, Hard budget 1000 ms. Levels: Easy depth 2, Medium depth 4, Hard deepens for the budget. Defaults: Dark Human, Light Computer, Hard, legal moves shown.
- The word "Othello" appears nowhere in the app or its bundle.
- No credentials in the repository. Never set `APPLE_ID` or `APPLE_PASSWORD` for a build.
- Git: branch `main`, one commit per task at least, short imperative subjects, no remote, no push.
- Claude cannot see the native window. Where a step says **Jonathan checks**, stop and ask him, listing what to look for.
- Record anything learned the hard way in `docs/risk-check.md`.

## Review Focus

1. A stale `:computer-move` (old `:search-id`; or arriving after New Game, a side switch, or undo) changes nothing. A current reply naming an illegal move counts as a failed search. (Task 3)
2. A stale `:timer` (New Game or undo during a pass notice) plays no pass. (Task 3)
3. Passes: one pass; the same side passing twice running; a computer that must pass gets no `:think`; a human that must pass needs no click. (Tasks 2, 3)
4. Endings: empties left on the board, a wipe-out, a tie. (Tasks 2, 3)
5. Switching a side to Computer on its turn gives exactly one `:think`; switching to Human while it thinks cancels; switching during a pass notice or after the end starts nothing. (Task 3)
6. Clicks are ignored on occupied or non-flipping cells, while thinking, during a pass notice, on a computer's turn, and after the end. (Task 3)
7. Computer against computer: New Game mid-search leaves exactly one live search and one timer chain. (Task 3)
8. Search: one legal move is returned without searching; `stop?` true from the start still returns a legal move; a fixed depth gives the same move on the JVM and under node. (Task 5)
9. Rules: flips in several directions at once; no wrap across a board edge. (Task 2)
10. Preferences: unreadable or out-of-range data gives defaults; `:save-prefs` only when something changed. Undo always lands on a human decision. (Tasks 3, 6)

---

### Task 1: Toolchain, scaffold, risk check

**Files:**
- Create: `.gitignore` (done with the docs commit), `package.json`, `deps.edn`, `shadow-cljs.edn`, `public/index.html`, `public/css/app.css`, `src/desdemona/main.cljs`, `src/desdemona/worker.cljs`, `src-tauri/` (generated), `docs/risk-check.md`

**Interfaces:**
- Produces: `npm run web` (shadow-cljs watch, page at `http://localhost:8280`), `npm run dev` (`tauri dev`), `npm test` (JVM then node), `npm run build:web` (clean `dist/`), `npm run build` (`tauri build --bundles app`).
- Produces: `desdemona.main/init` and `desdemona.worker/init` as module entry points; page loads `/js/shared.js` then `/js/main.js`; the worker is `(js/Worker. "/js/worker.js")`.

- [ ] **Step 1: Rust.** Run `rustup self update`, then `rustup default stable-aarch64-apple-darwin`. Pass: `cargo -V` reports 1.92 or later and `rustc -vV` shows `host: aarch64-apple-darwin`.

- [ ] **Step 2: npm.** `npm init -y`; dev dependencies `shadow-cljs@3.5.15`, `@tauri-apps/cli@2.13.0`; dependency `@tauri-apps/api@2.13.0`. Scripts:

```json
{
  "web": "shadow-cljs watch app",
  "dev": "tauri dev",
  "test": "clojure -Srepro -M:test && shadow-cljs compile test",
  "build:web": "rm -rf dist && mkdir -p dist && cp public/index.html dist/ && cp -R public/css dist/ && shadow-cljs release app --config-merge '{:output-dir \"dist/js\"}'",
  "build": "tauri build --bundles app",
  "shots": "node dev/shots.mjs"
}
```

- [ ] **Step 3: Clojure side.** `deps.edn`: paths `["src"]`; deps Clojure and `no.cjohansen/replicant {:mvn/version "2026.07.1"}`; alias `:cljs` with extra paths `["dev" "test"]` and `thheller/shadow-cljs {:mvn/version "3.5.15"}`; alias `:test` with extra path `"test"` and the cognitect test runner, coordinates and `:main-opts` copied from `../clechecs/deps.edn`. `shadow-cljs.edn`:

```clojure
{:deps     {:aliases [:cljs]}
 :dev-http {8280 "public"}
 :builds
 {:app  {:target     :browser
         :output-dir "public/js"
         :asset-path "/js"
         :modules    {:shared {:entries []}
                      :main   {:init-fn desdemona.main/init   :depends-on #{:shared}}
                      :worker {:init-fn desdemona.worker/init :depends-on #{:shared} :web-worker true}}}
  :test {:target :node-test :output-to "out/node-tests.js" :autorun true}}}
```

- [ ] **Step 4: A throwaway page that exercises every gate.** `main/init` renders with Replicant: the text `hello`; `tauri: yes|no` from `isTauri()`; `worker: <reply>` after posting `"ping"` to the worker and receiving `"pong"` (the worker answers any message with `"pong"`); `launches: N`, a counter kept in `localStorage`; and, inside Tauri only, a menu built with `@tauri-apps/api/menu` (app submenu with predefined About and Quit; a Game submenu with `New Game`, accelerator `CmdOrCtrl+N`) whose action sets the text `menu: new-game`. `index.html` has `<div id="app">`, the stylesheet, and the two scripts; `app.css` sets the page to `#000000` with `#e6e6e6` text.

- [ ] **Step 5: Tauri.** Run:

```bash
npx tauri init --ci -A Desdemona -W Desdemona -D ../dist -P http://localhost:8280 \
  --before-dev-command "npx shadow-cljs watch app" --before-build-command "npm run build:web"
```

Then in `src-tauri/tauri.conf.json`: `identifier` `com.jonathanhuston.desdemona`; the window `width` 720, `height` 860, `minWidth` 480, `minHeight` 600, `theme` `Dark`, `backgroundColor` `#000000`; leave `app.security.csp` unset. Leave `src-tauri/src/lib.rs` and `capabilities/default.json` as generated.

- [ ] **Step 6: Gates.** Record each as a row (Check | Result | How it was checked) in `docs/risk-check.md`, with the versions and date at the top.

| Gate | Pass means | Who |
|---|---|---|
| G1 | `npm run web`, then the page at `http://localhost:8280` shows `hello`, `tauri: no`, `worker: pong`, in WebKit | Claude (Playwright or the browser pane) |
| G2 | `npm run dev` opens a dark window with no white flash showing `hello`, `tauri: yes`, `worker: pong` | **Jonathan checks** |
| G3 | The window has a Game menu; New Game and Cmd+N both show `menu: new-game`; Cmd+Q quits | **Jonathan checks** |
| G4 | `npm run build` finishes; `find dist -name cljs-runtime` prints nothing; `du -sh dist` recorded | Claude |
| G5 | The built `src-tauri/target/release/bundle/macos/Desdemona.app` opens, shows `worker: pong`, and `launches:` goes up by one after quitting and reopening | **Jonathan checks** |
| G6 | `npm i -D playwright && npx playwright install webkit` works and a script can screenshot G1's page | Claude |
| G7 | `clojure -Srepro -M:test` and `npx shadow-cljs compile test` both run (zero tests is fine) | Claude |

If G2 or G5 shows no `worker: pong`, stop and bring options to Jonathan (shadow's `:esm` worker, `tauri-plugin-localhost`, or a sliced search on the main thread). If G5's counter does not rise, add `tauri-plugin-store` (`npx tauri add store`) and note it. If G6 fails, screenshots come from the browser pane and that goes in the risk check. Try reading the `tauri dev` page with `npx shadow-cljs cljs-eval`, since that webview is a shadow-cljs runtime; if it works, note it as a way for Claude to check the real web view.

- [ ] **Step 7: Commit.** `Scaffold Tauri 2 and shadow-cljs; record the risk check`.

---

### Task 2: Rules

**Files:**
- Create: `src/desdemona/rules.cljc`, `test/desdemona/boards.cljc`, `test/desdemona/rules_test.cljc`

**Interfaces:**
- Produces, in `desdemona.rules`:
  - `(defprotocol Rules (start [r]) (legal-moves [r pos]) (play [r pos move]) (over? [r pos]) (score [r pos]))`
  - A position is `{:board [64 cells] :to-move :dark|:light}`; a cell is `:dark`, `:light` or `nil`.
  - `legal-moves`: ascending cell indices; `[:pass]` when the side to move has none but the opponent has; `[]` when the game is over.
  - `play`: the next position with the opponent to move, for a cell or `:pass`; `nil` when `move` is not legal.
  - `score`: `{:dark n :light n}`.
  - `standard` (the implementation), `by-id` (`{:standard standard}`), `(opponent side)`.
- Produces, in `desdemona.boards` (test and dev helper): `(pos-of rows to-move)`, where `rows` is 8 strings of `D`, `L` and `.`; fewer than 8 rows are padded with empty rows.

- [ ] **Step 1: Write the failing tests.** With `S` as `r/standard`, `pos` as `b/pos-of`, and `(defn play [p move] (r/play S p move))`. In `pos-of`, an empty string is an empty row.

```clojure
(deftest opening
  (let [p (r/start S)]
    (is (= :dark (:to-move p)))
    (is (= [:light :dark] [(get-in p [:board 27]) (get-in p [:board 28])]))
    (is (= [:dark :light] [(get-in p [:board 35]) (get-in p [:board 36])]))
    (is (= [19 26 37 44] (r/legal-moves S p)))
    (is (= {:dark 2 :light 2} (r/score S p)))))

(deftest a-move-flips-and-passes-the-turn
  (let [p (r/play S (r/start S) 19)]
    (is (= :light (:to-move p)))
    (is (= :dark (get-in p [:board 27])))
    (is (= {:dark 4 :light 1} (r/score S p)))))

(deftest illegal-moves-give-nil
  (is (nil? (r/play S (r/start S) 0)))      ; flips nothing
  (is (nil? (r/play S (r/start S) 27)))     ; occupied
  (is (nil? (r/play S (r/start S) :pass)))) ; a move exists

(deftest flips-in-several-directions
  (let [p (pos ["........" "........" "........" "....LD.." "...LL..." "...D.D.."] :dark)
        q (r/play S p 27)]
    (is (= [:dark :dark :dark] (map (:board q) [28 35 36])))))

(deftest no-wrap-across-an-edge
  (let [p (pos ["......DL"] :dark)]         ; 6 Dark, 7 Light, 8 empty on the next row
    (is (= [:pass] (r/legal-moves S p)))
    (is (= [5] (r/legal-moves S (r/play S p :pass))))))

(deftest pass-then-wipe-out
  (let [p (pos ["DL......"] :light)]
    (is (= [:pass] (r/legal-moves S p)))
    (is (false? (r/over? S p)))
    (let [q (-> p (play :pass) (play 2))]
      (is (r/over? S q))
      (is (= [] (r/legal-moves S q)))
      (is (= {:dark 3 :light 0} (r/score S q))))))

(deftest the-same-side-passes-twice
  (let [p  (pos ["DL......" "........" "DL......"] :light)
        p2 (-> p (play :pass) (play 2))]
    (is (= [2 18] (r/legal-moves S (play p :pass))))
    (is (= [:pass] (r/legal-moves S p2)))
    (is (r/over? S (-> p2 (play :pass) (play 18))))))

(deftest ends-with-empties-and-a-tie
  (let [p (pos ["D......." "" "" "" "" "" "" ".......L"] :dark)]
    (is (r/over? S p))
    (is (= {:dark 1 :light 1} (r/score S p)))))
```

- [ ] **Step 2: Run them and see them fail.** `clojure -Srepro -M:test`. Expected: the namespace does not compile.

- [ ] **Step 3: Implement `rules.cljc`.** Precompute, for each cell, the rays walked outward in the eight directions (as `RAYS` in `../othello/othello.red`), which is what makes wrapping impossible. `standard` is a `defrecord` or `reify` with no state.

- [ ] **Step 4: Run both suites.** `npm test`. Expected: all pass on the JVM and under node.

- [ ] **Step 5: Commit.** `Add the rules interface and the standard rules`.

---

### Task 3: Logic

**Files:**
- Create: `src/desdemona/logic.cljc`, `test/desdemona/logic_test.cljc`

**Interfaces:**
- Consumes: `desdemona.rules` as in Task 2.
- Produces, in `desdemona.logic`:
  - `default-prefs` = `{:players {:dark :human :light :computer} :level :hard :show-legal? true}`
  - `levels` = `{:easy {:max-depth 2} :medium {:max-depth 4} :hard {:budget-ms 1000}}`; `pass-ms` 2000; `move-ms` 800
  - `(sanitize-prefs x)` → prefs; each setting falls back to its default separately
  - `(init prefs)` → state: `{:rules-id :standard :pos (start) :players … :level … :show-legal? … :history [] :last-move nil :notice nil :thinking? false :search-id 0 :turn-id 0 :game-id 0}`. No effects; the caller follows with `{:type :new-game}`.
  - `(step state event)` → `[state' effects]`; an unknown event gives `[state []]`
  - `(prefs state)`, `(counts state)` → `{:dark n :light n}`, `(over? state)`, `(can-undo? state)`
  - `(targets state)` → the set of cells a human may click now (empty unless a human is to move, no pass notice is up, nothing is being searched, and the game is on)
  - `(status state)` → `{:text string :side :dark|:light|nil}`, texts exactly as in the spec
  - `(menu-state state)` → `{:players … :level … :show-legal? … :can-undo? …}`
- Events: `{:type :new-game}`, `{:type :cell-clicked :cell n}`, `{:type :set-player :side s :kind :human|:computer}`, `{:type :set-level :level k}`, `{:type :set-show-legal :value bool}`, `{:type :undo}`, `{:type :computer-move :search-id n :move m}`, `{:type :search-failed :search-id n}`, `{:type :timer :turn-id n}`.
- Effects: `[:think {:search-id n :rules-id :standard :pos pos :max-depth d|nil :budget-ms ms|nil :min-ms 800}]`, `[:cancel-search]`, `[:after 2000 {:type :timer :turn-id n}]`, `[:save-prefs prefs]`.
- State details later tasks rely on: `:last-move` is `{:cell n :side s :flipped [cells]}` or `nil` (`nil` after a pass, undo or New Game); `:notice` is `nil`, `{:kind :pass :side s}` or `{:kind :failed :side s}`; `:history` is a vector of `{:pos p :last-move m}`, oldest first.

Turn flow, used after every replacement of the position (which also raises `:turn-id` and clears `:notice`): game over → nothing; the only legal move is `:pass` → set the pass notice and emit the `:after` timer; a computer is to move → raise `:search-id`, set `:thinking?`, emit `:think` with the level's limits; otherwise wait. The `:timer` for the current turn plays the pass. `:set-level` takes effect from the next search.

- [ ] **Step 1: Write the failing tests.** Helpers as in `../clechecs/test/clechecs/ui/logic_test.clj`: `(run state & events)` folds `step` and returns `[state all-effects]`; `(fx-of effects kind)` filters; `hh`, `hc`, `cc` are `init` + `:new-game` with human/human, human/computer (the default) and computer/computer; `(at pos state)` puts a test position in place. Tag each `deftest` with its Review Focus number. Tests and their assertions:

| Test | Asserts |
|---|---|
| `new-game-human-first` (—) | `hc`: no `:think`, `targets` = `#{19 26 37 44}`, status `{:text "Dark's turn" :side :dark}` |
| `human-move-then-computer-thinks` (—) | click 19 → Dark on 27, `:last-move` `{:cell 19 :side :dark :flipped [27]}`, one `:think` with `:budget-ms 1000 :min-ms 800` and the new `:search-id`, status `"Light is thinking..."` |
| `levels-shape-the-think` (—) | `:easy` → `:max-depth 2`, no `:budget-ms`; `:medium` → `:max-depth 4` |
| `computer-reply-is-applied` (—) | matching `:computer-move` with a legal move → position changes, `:thinking?` false, `:turn-id` raised |
| `stale-reply-is-dropped` (1) | old `:search-id`; reply after `:new-game`; after `:set-player` to Human; after `:undo`: state unchanged, effects `[]` |
| `illegal-reply-is-a-failure` (1) | current id, move 0 → that side `:human`, notice `{:kind :failed …}`, one `:save-prefs`, status `"The computer failed to move. Light is now Human."` |
| `pass-is-announced-then-played` (3) | `hh` at `["DL......"]`, Light to move, via a move that reaches it or `at`: notice `{:kind :pass :side :light}`, one `[:after 2000 {:type :timer …}]`, status `"Light has no move and must pass"`, `targets` empty; the `:timer` → Dark to move, notice `nil` |
| `computer-passer-gets-no-think` (3) | same position in `cc`: no `:think` until the timer; after it, one `:think` for Dark |
| `same-side-passes-twice` (3) | `hh` at `["DL......" "........" "DL......"]`: timer, click 2, second notice and timer, timer, click 18 → over |
| `stale-timer-plays-nothing` (2) | `:new-game` or `:undo` during a notice, then the old `:timer` → unchanged, `[]` |
| `endings` (4) | wipe-out → `"Dark wins 3 to 0"`; a tie position → `{:text "It's a tie, 1 all" :side nil}`; Light ahead → `"Light wins …"` with Light's count first; no `:think` or `:after` after the end |
| `clicks-that-do-nothing` (6) | occupied cell, non-flipping cell, any cell while thinking, during a notice, on a computer's turn, after the end → unchanged, `[]` |
| `switching-players` (5) | to Computer on its own turn → exactly one `:think` and one `:save-prefs`; to Human while it thinks → one `:cancel-search`, `:thinking?` false, `:search-id` raised; during a notice or after the end → `:save-prefs` only; same value again → `[]` |
| `new-game-mid-search` (7) | `cc`, then `:new-game` → exactly one `:cancel-search` and one `:think`; the earlier reply is then dropped; `:game-id` raised |
| `undo` (10) | `hc`: click, reply, `:undo` → the opening, Dark to move, `:last-move` nil, `can-undo?` false; `:undo` while thinking → one `:cancel-search` and the position before the click; `hh` → back one move; `cc` or empty history → `[]`; undo across a pass lands on a position with a real move |
| `prefs` (10) | `(sanitize-prefs nil)`, `"junk"`, `{:level :godlike}`, `{:players {:dark :robot}}` → defaults for the bad parts only; `:set-level` and `:set-show-legal` emit `:save-prefs` only on change; `:set-show-legal false` empties nothing in `targets` (the view hides dots, clicks still work) |

- [ ] **Step 2: Run them and see them fail.** `clojure -Srepro -M:test`.

- [ ] **Step 3: Implement `logic.cljc`.** `step` is a multimethod on `:type`, as `clechecs.ui.logic`. The flipped cells of a move are the cells whose colour changed, other than the cell played.

- [ ] **Step 4: Run both suites.** `npm test`. Expected: all pass both ways.

- [ ] **Step 5: Commit.** `Add the game logic as state and effects`.

---

### Task 4: A playable board

**Files:**
- Create: `src/desdemona/view.cljs`, `test/desdemona/view_test.cljs`, `dev/desdemona/dev.cljs`, `dev/shots.mjs`
- Modify: `src/desdemona/main.cljs`, `src/desdemona/worker.cljs`, `public/css/app.css`, `shadow-cljs.edn` (add `:devtools {:preloads [desdemona.dev]}` to `:app`)

**Interfaces:**
- Consumes: `desdemona.logic` and `desdemona.rules` as above.
- Produces: `(desdemona.view/view state)` → hiccup. Every handler is an event map from Task 3, for example `:on {:click {:type :cell-clicked :cell 19}}`.
- Produces: `(desdemona.main/dispatch! event)`; effects run in order.
- Produces the worker messages, both EDN strings. Request: the `:think` map without `:min-ms`. Reply: `{:search-id n :move m}`.
- Produces, in dev builds only (guarded by `(exists? js/window)`, because preloads also run in the worker): `window.desdemona.dispatch(ednString)` and `window.desdemona.load(ednString)`, which merges a state map over the current state and re-renders.

Structure of the hiccup, which the stylesheet and Task 6 rely on:

```clojure
[:main.app
 [:header.counts [:span.count.dark "Dark: 2"] [:span.count.light "Light: 2"]]
 [:div.board                                   ; 64 children, in index order
  [:button.cell {:replicant/key 19 :class [...]}   ; "target" when in (targets state)
   [:span.dot]                                 ; only when a target and :show-legal?
   [:div.stone.dark {:replicant/key [game-id 19]}  ; .dark or .light; "last" on :last-move's cell
    [:div.face.dark] [:div.face.light]]]]
 [:p.status.dark "Dark's turn"]                ; class from (:side (status state)), none for nil
 [:footer.controls ...]]                       ; Dark: Human|Computer, Light: …, Level: …, Undo, New Game
```

The three switch buttons cycle their value on click (`:set-player`, `:set-level`). Undo is `disabled` unless `can-undo?`.

- [ ] **Step 1: Write the failing view tests** (node only). For the default state after `:new-game`: 64 `button.cell`; 4 `.stone`; 4 `.dot`; with `:show-legal? false`, 0 `.dot`; the handler on cell 19 is `{:type :cell-clicked :cell 19}`; the status element has class `dark` and text `Dark's turn`; Undo is disabled.

- [ ] **Step 2: Run and see them fail.** `npx shadow-cljs compile test`.

- [ ] **Step 3: Implement `view.cljs` and the stylesheet.** Board as a CSS grid, square, sized from the smaller of the window's width and available height, 2 px gaps. Colours as CSS variables from Global Constraints. Each stone has a thin lighter rim and a soft highlight. No flip animation yet: the stone shows the face for its class.

- [ ] **Step 4: Implement `main.cljs`.** `defonce` state atom from `(logic/init (sanitize-prefs stored))`; `replicant.dom/set-dispatch!` forwards handler data to `dispatch!`; `dispatch!` applies `step`, re-renders, then runs effects: `:think` posts to the worker and delivers the reply no sooner than `:min-ms` after the request; `:cancel-search` terminates the worker (a new one is made on the next `:think`); `:after` is `setTimeout`; `:save-prefs` is a no-op until Task 6. A worker `error` event dispatches `:search-failed`. `init` dispatches `{:type :new-game}`. Rendering again on `^:dev/after-load`.

- [ ] **Step 5: A stand-in opponent.** `worker.cljs` reads the request and replies with a random member of `(rules/legal-moves …)`. This proves the `:think` path before the search exists.

- [ ] **Step 6: Screenshots.** `dev/shots.mjs` (Playwright WebKit, window 720 x 860, device scale 2) loads the dev URL, sets states through `window.desdemona.load`, and writes to `docs/screenshots/`: `opening.png`, `midgame.png` (dots visible), `pass.png`, `thinking.png`, `gameover.png`, `narrow.png` (480 x 600). Read every image. Check: stones are round and centred, Dark stones stand clear of the squares, nothing overflows at 480 x 600. If Dark stones sink into the board, stop and take square-colour alternatives to Jonathan with screenshots.

- [ ] **Step 7: Play it.** In the browser at the dev URL: a human game to the end against the random opponent, both sides Human, both sides Computer, New Game mid-move, Undo.

- [ ] **Step 8: Commit.** `Add the board view and a playable game`.

---

### Task 5: Search, worker, levels

**Files:**
- Create: `src/desdemona/search.cljc`, `test/desdemona/search_test.cljc`, `dev/desdemona/bench.cljc`
- Modify: `src/desdemona/worker.cljs`

**Interfaces:**
- Consumes: the `Rules` protocol and a position's `:to-move`. Nothing else from `rules`.
- Produces, in `desdemona.search`:
  - `(best-move rules pos opts)` → `{:move m :depth d :score s :nodes n}`, or `nil` when there is no legal move. `opts`: `:evaluate` (required; `(fn [pos])` → score for the side to move), `:max-depth` (default 64), `:stop?` (default never), `:order` (default `identity`; applied to the root moves before the first depth, for shuffling).
  - `(evaluator rules-id)` → the evaluate function: `standard-eval` for `:standard`, otherwise the stone difference.
  - `weights`: the 64 values of `WEIGHTS` in `../othello/othello.red`, copied exactly.
- The reply to the page gains `:depth`.

Search rules: negamax with alpha-beta; iterative deepening from depth 1; depth 1 ignores `stop?`; at deeper depths `stop?` is called at every node and a true result abandons that depth, keeping the previous depth's answer. A finished game scores 1000 x (mover's stones − opponent's). A `:pass` node does not reduce the depth. Moves are tried in descending `weights`, the previous depth's best first. One legal move returns at once with `:depth 0 :nodes 0`. `standard-eval`: with more than 12 empty cells, the sum of `weights` on the mover's stones minus the opponent's; otherwise the stone difference.

- [ ] **Step 1: Write the failing tests.**

| Test | Asserts |
|---|---|
| `takes-a-corner` | `[".LD....." "" "" "..DL...."]`, Dark to move, `:max-depth 1` → `:move 0` |
| `sees-the-win` | `["DL......" "" "DL......"]`, Dark to move (two legal moves, 2 and 18; either wipes Light out after its pass), `:max-depth 2` → `:move 2`, `:score 6000` |
| `passes-when-it-must` (3) | `["DL......"]`, Light to move → `{:move :pass :depth 0 :nodes 0}` |
| `one-move-skips-the-search` (8) | `["DL......"]`, Dark to move → `{:move 2 :depth 0 :nodes 0}` (score not asserted) |
| `stop-at-once-still-answers` (8) | opening, `:stop? (constantly true)` → `:move` is one of `[19 26 37 44]`, `:depth 1` |
| `stop-keeps-the-last-full-depth` (8) | `:stop?` true after 200 calls → `:depth` at least 1 and the move legal |
| `fixed-depth-is-the-same-everywhere` (8) | opening and one midgame position at `:max-depth 4`: assert the literal move and score. Get the literals from the JVM run, write them into the test, and confirm node agrees |
| `counts-exactly-near-the-end` | `standard-eval` on a position with 12 empties equals the stone difference; with 13 it equals the weighted sum |
| `game-over-gives-nil` | a finished position → `nil` |
| `unknown-rules-get-stone-difference` | `((evaluator :other) pos)` equals the stone difference |

- [ ] **Step 2: Run and see them fail.** `clojure -Srepro -M:test`.

- [ ] **Step 3: Implement `search.cljc`.** The abandon-this-depth signal is a thrown `ex-info` caught in `best-move`.

- [ ] **Step 4: Run both suites.** `npm test`.

- [ ] **Step 5: Measure.** `dev/desdemona/bench.cljc` runs `best-move` on the opening and a midgame position for 1000 ms and prints depth and nodes per second. Run it on the JVM and under node, and in WebKit through the worker. Record the three results in `docs/risk-check.md`. If WebKit reaches less than depth 5 in a second from the opening, speed up the internals of `standard` (the position's shape and the protocol stay as they are), rerun `npm test`, and record the new figures.

- [ ] **Step 6: The real worker.** `worker.cljs` runs `best-move` with `(evaluator rules-id)`, the request's `:max-depth`, a `stop?` built from `performance.now` and `:budget-ms` (never, when there is no budget), and `shuffle` as `:order`. Main adds a watchdog: no reply by budget + 5000 ms terminates the worker and dispatches `:search-failed`.

- [ ] **Step 7: Play it.** In the browser: a game at each level; the status reads "Light is thinking..." and the page stays responsive on Hard; both sides Computer plays to a result; New Game and Undo mid-search leave no stray move.

- [ ] **Step 8: Commit.** `Add the search and run it in a worker`.

---

### Task 6: Polish

**Files:**
- Modify: `src/desdemona/view.cljs`, `src/desdemona/main.cljs`, `public/css/app.css`, `dev/shots.mjs`, `test/desdemona/view_test.cljs`

**Interfaces:**
- Consumes: `(logic/menu-state state)`, `:last-move`, `:game-id`.
- Produces: preferences as EDN in `localStorage` under `desdemona.prefs` (or the store plugin if G5 failed).
- Produces, inside Tauri: the native menu. App: About Desdemona, Hide, Quit. Game: New Game `CmdOrCtrl+N`; Undo `CmdOrCtrl+Z`; Dark: Human / Computer; Light: Human / Computer; Level: Easy / Medium / Hard; Show Legal Moves `CmdOrCtrl+L`. Window: Minimize, Close. Check marks and Undo's enabled state follow `menu-state`.

- [ ] **Step 1: Stones that turn.** The stone's class change rotates it (`rotateY`, about 400 ms) to show the other face; keep `-webkit-backface-visibility` beside the standard property and no `opacity` on faces. Each flipped stone gets an inline `transition-delay` of 60 ms x its distance (the larger of the row and column differences) from `:last-move`'s cell; with no `:last-move`, no delay. A new stone scales in through `:replicant/mounting`. Add to the view tests: after click 19 the stone on 27 has a delay of `60ms` and the one on 19 has class `last`.

- [ ] **Step 2: Last-move marker and target hover.** A small mark on the `last` stone; a target square brightens under the pointer.

- [ ] **Step 3: Keys.** A `keydown` listener, ignoring events with any modifier: `n` New Game, `u` Undo, `l` toggles Show Legal Moves.

- [ ] **Step 4: Saved settings.** `:save-prefs` writes; start-up reads through `sanitize-prefs`. Storage errors are swallowed and the defaults used.

- [ ] **Step 5: Menu.** Built once (`defonce`), only when `isTauri()`. Each item's action calls `dispatch!`. After every `dispatch!`, if `menu-state` differs from the last one shown, update the items. If any menu call needs a permission beyond `core:default`, add exactly that permission to `src-tauri/capabilities/default.json` and note it in the risk check.

- [ ] **Step 6: Screenshots.** Add `flipping.png` (taken 250 ms after a move that flips at least three stones) and retake the rest. Read them.

- [ ] **Step 7: Jonathan checks**, in `npm run dev`: stones turn smoothly and in sequence; the window stays responsive while Light thinks on Hard; every menu item works and its check mark follows the buttons; Cmd+N, Cmd+Z, Cmd+L and plain N, U, L work; settings survive quitting and reopening.

- [ ] **Step 8: Commit.** `Add flip animation, menus, keys and saved settings`.

---

### Task 7: Package and tidy

**Files:**
- Create: `src-tauri/app-icon.svg`, `src-tauri/icons/*` (generated), `README.md`
- Modify: `src-tauri/tauri.conf.json`, `CLAUDE.md`, `docs/risk-check.md`

- [ ] **Step 1: Icon.** Draw `app-icon.svg`: a dark rounded tile with one `#e0c299` and one `#87421f` disc. `npx tauri icon src-tauri/app-icon.svg`. Show Jonathan the 512 px PNG.

- [ ] **Step 2: Signed build.** Confirm the certificate with `security find-identity -v -p codesigning`. Build with `APPLE_SIGNING_IDENTITY` set, in the shell only, to the Developer ID Application identity it lists: `npm run build`. Pass: `codesign --verify --deep --strict -v Desdemona.app` succeeds, `codesign -d --verbose=2` shows `flags=…runtime`, `find dist -name cljs-runtime` prints nothing, and `grep -ri othello` over the `.app`'s `Info.plist` and `dist/` finds nothing. A keychain prompt may appear for Jonathan.

- [ ] **Step 3: Ask Jonathan before sending anything to Apple.** On his yes: `ditto -c -k --keepParent Desdemona.app Desdemona.zip`; `xcrun notarytool submit Desdemona.zip --keychain-profile clechecs-notary --wait`; `xcrun stapler staple Desdemona.app`. Pass: `spctl -a -vv Desdemona.app` reports `Notarized Developer ID`.

- [ ] **Step 4: Disk image.** Stage the stapled app beside a symlink to `/Applications`; `hdiutil create -volname Desdemona -srcfolder <staging> -ov -format UDZO Desdemona.dmg`; `codesign --sign <identity> --timestamp Desdemona.dmg`; notarise and staple it the same way. Pass: `spctl -a -t open --context context:primary-signature -v Desdemona.dmg` accepts it.

- [ ] **Step 5: Jonathan checks** the app from the dmg: opens by double-click with no Gatekeeper warning, the icon is right, a full game plays, settings persist.

- [ ] **Step 6: Documents.** Cut `CLAUDE.md` down to what stays true (commands, layout, conventions, gotchas found). Write `README.md` after `../clechecs/README.md`'s shape: what it is, getting it running, playing, how it is built, tests, releasing. Finish `docs/risk-check.md`.

- [ ] **Step 7: Commit.** `Package Desdemona; write the README and trim CLAUDE.md`.
