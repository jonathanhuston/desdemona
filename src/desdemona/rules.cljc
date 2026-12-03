(ns desdemona.rules
  "The rules of the game behind one small interface, so a variant can be
  added as a second implementation without touching the search, the logic
  or the view.

  A position is {:board [64 cells] :to-move :dark|:light}. A cell is :dark,
  :light or nil, and cell index = row * 8 + column, row 0 at the top.")

(defprotocol Rules
  (start [r] "The opening position.")
  (legal-moves [r pos]
    "Ascending cell indices; [:pass] when the side to move has none but the
    opponent has; [] when the game is over.")
  (play [r pos move]
    "The next position, with the opponent to move, for a cell or :pass;
    nil when `move` is not legal.")
  (over? [r pos] "True when neither side can move.")
  (score [r pos] "{:dark n :light n}"))

(defn opponent [side]
  (if (= side :dark) :light :dark))

(def ^:private directions
  [[-1 -1] [-1 0] [-1 1] [0 -1] [0 1] [1 -1] [1 0] [1 1]])

(def ^:private rays
  "For each cell, the rays walked outward in the eight directions, as
  vectors of cell indices. Rays are cut at the board edge, so a line can
  never wrap from one row to the next. Rays shorter than 2 are left out:
  they can never bracket a stone."
  (vec
   (for [row (range 8) col (range 8)]
     (vec
      (for [[dr dc] directions
            :let [ray (vec (for [n (range 1 8)
                                 :let [r (+ row (* n dr))
                                       c (+ col (* n dc))]
                                 :while (and (< -1 r 8) (< -1 c 8))]
                             (+ (* r 8) c)))]
            :when (>= (count ray) 2)]
        ray)))))

(defn- flips-for
  "Cells flipped if `side` plays on empty cell `i`; empty when the move
  flips nothing."
  [board side i]
  (let [other (opponent side)]
    (into []
          (mapcat (fn [ray]
                    (let [run (vec (take-while #(= other (board %)) ray))
                          n   (count run)]
                      (when (and (pos? n) (< n (count ray))
                                 (= side (board (ray n))))
                        run))))
          (rays i))))

(defn- cell-moves [board side]
  (filterv #(and (nil? (board %)) (seq (flips-for board side %)))
           (range 64)))

(defn- opening-board []
  (-> (vec (repeat 64 nil))
      (assoc 27 :light 28 :dark 35 :dark 36 :light)))

(defrecord StandardRules []
  Rules
  (start [_] {:board (opening-board) :to-move :dark})
  (legal-moves [_ {:keys [board to-move]}]
    (let [mine (cell-moves board to-move)]
      (cond
        (seq mine) mine
        (seq (cell-moves board (opponent to-move))) [:pass]
        :else [])))
  (play [r {:keys [board to-move] :as pos} move]
    (when (some #{move} (legal-moves r pos))
      (if (= move :pass)
        (assoc pos :to-move (opponent to-move))
        {:board   (reduce #(assoc %1 %2 to-move)
                          (assoc board move to-move)
                          (flips-for board to-move move))
         :to-move (opponent to-move)})))
  (over? [r pos] (empty? (legal-moves r pos)))
  (score [_ {:keys [board]}]
    {:dark  (count (filter #{:dark} board))
     :light (count (filter #{:light} board))}))

(def standard (->StandardRules))

(def by-id {:standard standard})
