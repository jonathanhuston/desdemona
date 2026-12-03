(ns desdemona.search
  "The computer player: negamax with alpha-beta pruning, deepened one ply at
  a time until a depth limit or until the caller's `stop?` says so.

  Pure. It sees the game only through the Rules protocol and a position's
  :to-move; the board itself is read only by the evaluation and by the
  move ordering by cell weight. There is no clock and no randomness here:
  time is the caller's `stop?` and shuffling the caller's `:order`."
  (:require [desdemona.rules :as r]))

(def weights
  "The value of a stone on each cell, row 0 at the top: corners are worth
  most, the cells that give a corner away least."
  [100 -20  10   5   5  10 -20 100
   -20 -50  -2  -2  -2  -2 -50 -20
    10  -2   3   1   1   3  -2  10
     5  -2   1   0   0   1  -2   5
     5  -2   1   0   0   1  -2   5
    10  -2   3   1   1   3  -2  10
   -20 -50  -2  -2  -2  -2 -50 -20
   100 -20  10   5   5  10 -20 100])

(def ^:private infinity 1000000)

(def ^:private win-scale
  "A decided game always outweighs any positional score."
  1000)

(def ^:private endgame-empties
  "From this many empty cells down, positions are judged by stones alone."
  12)

;; ---------------------------------------------------------------- evaluation

(defn- stone-difference
  "The side to move's stones minus the opponent's."
  [{:keys [board to-move]}]
  (reduce (fn [n cell] (cond (nil? cell) n (= cell to-move) (inc n) :else (dec n)))
          0 board))

(defn standard-eval
  "Score for the side to move: with more than 12 empty cells the sum of
  `weights` on its stones minus the sum on the opponent's; otherwise the
  stone difference."
  [{:keys [board to-move] :as pos}]
  (loop [i 0 empties 0 weighted 0]
    (if (< i 64)
      (let [cell (board i)]
        (cond (nil? cell)       (recur (inc i) (inc empties) weighted)
              (= cell to-move)  (recur (inc i) empties (+ weighted (weights i)))
              :else             (recur (inc i) empties (- weighted (weights i)))))
      (if (> empties endgame-empties) weighted (stone-difference pos)))))

(defn evaluator
  "The evaluate function for a rules id: `standard-eval` for :standard,
  the stone difference for anything else."
  [rules-id]
  (if (= rules-id :standard) standard-eval stone-difference))

;; ---------------------------------------------------------------- search

(defn- final-score
  "A finished game: win-scale x (the mover's stones - the opponent's)."
  [rules {:keys [to-move] :as pos}]
  (let [counts (r/score rules pos)
        mine (get counts to-move 0)]
    (* win-scale (- mine (- (reduce + (vals counts)) mine)))))

(defn- by-weight
  "Moves in descending cell weight; a stable sort, so equal weights keep
  the order they came in."
  [moves]
  (sort-by #(- (get weights % 0)) moves))

(defn- abandon! []
  (throw (ex-info "search stopped" {::abandon true})))

(defn- negamax-fn
  "The negamax function for one search: (negamax pos depth alpha beta) is
  the score of `pos` for its side to move. Counts nodes into `nodes`, sets
  `cut?` when a position is judged by evaluation rather than by the end of
  the game, and abandons the search when `stop?` (if any) says so."
  [rules evaluate stop? nodes cut?]
  (fn negamax [pos depth alpha beta]
    (vswap! nodes inc)
    (when (and stop? (stop?)) (abandon!))
    (let [moves (r/legal-moves rules pos)]
      (cond
        (empty? moves) (final-score rules pos)

        (zero? depth) (do (vreset! cut? true) (evaluate pos))

        ;; A pass costs no depth: the same side's opponent moves again.
        (= [:pass] moves)
        (- (negamax (r/play rules pos :pass) depth (- beta) (- alpha)))

        :else
        (loop [[m & more] (by-weight moves) alpha alpha best (- infinity)]
          (let [score (- (negamax (r/play rules pos m) (dec depth) (- beta) (- alpha)))
                best (max best score)
                alpha (max alpha best)]
            (if (or (>= alpha beta) (empty? more))
              best
              (recur more alpha best))))))))

(defn- search-root
  "Search every root move to `depth`; {:move m :score s}, ties going to the
  earliest move."
  [negamax rules pos moves depth]
  (loop [[m & more] moves alpha (- infinity) found nil]
    (let [score (- (negamax (r/play rules pos m) (dec depth) (- infinity) (- alpha)))
          [alpha found] (if (> score alpha) [score {:move m :score score}] [alpha found])]
      (if (seq more) (recur more alpha found) found))))

(defn- single-move
  "The answer when there is only one move: no search, a static score."
  [rules pos evaluate move]
  (let [next-pos (r/play rules pos move)
        score (if (r/over? rules next-pos)
                (final-score rules next-pos)
                (evaluate next-pos))]
    {:move move :depth 0 :score (- score) :nodes 0}))

(defn best-move
  "The best move found for the side to move in `pos`:
  {:move m :depth d :score s :nodes n}, :score from the point of view of
  the side to move and :depth the deepest search completed; nil when there
  is no legal move.

  opts: :evaluate (required) (fn [pos]) → score for the side to move;
  :max-depth (default 64); :stop? (fn []) → true to stop (default never),
  called at every node of each depth after the first, a depth it stops
  being abandoned for the previous depth's answer; :order (default
  identity) applied to the root moves before the first depth, to shuffle
  moves of equal weight.

  Deepening also stops once a depth is completed without judging any
  position by evaluation: that search already saw every game to its end."
  [rules pos {:keys [evaluate max-depth stop? order]}]
  (let [moves (r/legal-moves rules pos)
        max-depth (or max-depth 64)
        order (or order identity)]
    (cond
      (empty? moves) nil
      (= 1 (count moves)) (single-move rules pos evaluate (first moves))
      :else
      (let [nodes (volatile! 0)
            cut? (volatile! false)]
        (loop [depth 1
               root (vec (by-weight (order moves)))
               result nil]
          (if (> depth max-depth)
            result
            (let [negamax (negamax-fn rules evaluate (when (> depth 1) stop?) nodes cut?)
                  _ (vreset! cut? false)
                  found (try
                          (search-root negamax rules pos root depth)
                          (catch #?(:clj clojure.lang.ExceptionInfo :cljs ExceptionInfo) e
                            (if (::abandon (ex-data e)) nil (throw e))))]
              (if (nil? found)
                (assoc result :nodes @nodes)
                (let [{:keys [move score]} found
                      result {:move move :depth depth :score score :nodes @nodes}]
                  (if @cut?
                    (recur (inc depth) (into [move] (remove #{move}) root) result)
                    result))))))))))
