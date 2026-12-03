(ns desdemona.search-test
  (:require [clojure.test :refer [deftest is]]
            [desdemona.boards :as b]
            [desdemona.rules :as r]
            [desdemona.search :as s]))

(def S r/standard)
(def pos b/pos-of)
(def ev (s/evaluator :standard))

(defn best [p & {:as opts}]
  (s/best-move S p (merge {:evaluate ev :order identity} opts)))

(defn stone-difference [p]
  (let [side (:to-move p)
        board (:board p)]
    (- (count (filter #{side} board))
       (count (filter #{(r/opponent side)} board)))))

(def midgame
  (pos ["........"
        "..L....."
        "..LLLD.."
        "..DLDD.."
        "..DDLD.."
        "...LDL.."
        "....D..."
        "........"]
       :dark))

(deftest takes-a-corner
  (let [p (pos [".LD....." "" "" "..DL...."] :dark)]
    (is (= [0 28] (r/legal-moves S p)))
    (is (= 0 (:move (best p :max-depth 1))))))

(deftest sees-the-win
  (let [p (pos ["DL......" "" "DL......"] :dark)
        result (best p :max-depth 2)]
    (is (= [2 18] (r/legal-moves S p)))
    (is (= [:pass] (r/legal-moves S (r/play S p 2))))
    ;; Either move wins: depth 1 prefers 18 on evaluation, and the tie at depth 2 keeps the move tried first.
    (is (#{2 18} (:move result)))
    (is (= 6000 (:score result)))))

(deftest a-solved-position-stops-deepening
  (let [result (best (pos ["DL......" "" "DL......"] :dark))]
    (is (= 6000 (:score result)))
    (is (<= (:depth result) 3))))

(deftest passes-when-it-must
  (let [p (pos ["DL......"] :light)]
    (is (= [:pass] (r/legal-moves S p)))
    (is (= {:move :pass :depth 0 :nodes 0}
           (select-keys (best p) [:move :depth :nodes])))))

(deftest one-move-skips-the-search
  (let [p (pos ["DL......"] :dark)]
    (is (= [2] (r/legal-moves S p)))
    (is (= {:move 2 :depth 0 :nodes 0}
           (select-keys (best p) [:move :depth :nodes])))))

(deftest stop-at-once-still-answers
  (let [result (best (r/start S) :stop? (constantly true))]
    (is (some #{(:move result)} [19 26 37 44]))
    (is (= 1 (:depth result)))
    (is (pos? (:nodes result)))))

(deftest stop-keeps-the-last-full-depth
  (let [calls (atom 0)
        stop? (fn [] (> (swap! calls inc) 200))
        result (best (r/start S) :stop? stop?)]
    (is (>= (:depth result) 1))
    (is (< (:depth result) 64))
    (is (some #{(:move result)} (r/legal-moves S (r/start S))))
    (is (= (select-keys (best (r/start S) :max-depth (:depth result)) [:move :score])
           (select-keys result [:move :score])))))

(deftest fixed-depth-is-the-same-everywhere
  (is (= {:move 19 :score 0 :depth 4}
         (select-keys (best (r/start S) :max-depth 4) [:move :score :depth])))
  (is (= {:move 2 :score 0 :depth 4}
         (select-keys (best midgame :max-depth 4) [:move :score :depth]))))

(deftest counts-exactly-near-the-end
  (let [rows ["DDDDDDDD" "DDDDDDDD" "DDDDDDDD" "DDDDDDDD"
              "LLLLLLLL" "LLLLLLLL" "DDLL...." ""]
        twelve (pos rows :dark)
        thirteen (pos (assoc rows 6 "DDL.....") :light)
        weighted (fn [p]
                   (reduce + (map (fn [w c]
                                    (cond (= c (:to-move p)) w
                                          (nil? c) 0
                                          :else (- w)))
                                  s/weights (:board p))))]
    (is (= 12 (count (filter nil? (:board twelve)))))
    (is (= 13 (count (filter nil? (:board thirteen)))))
    (is (= 16 (stone-difference twelve)))
    (is (= 16 (s/standard-eval twelve)))
    (is (not= (stone-difference thirteen) (weighted thirteen)))
    (is (= (weighted thirteen) (s/standard-eval thirteen)))))

(deftest weights-are-the-table
  (is (= 64 (count s/weights)))
  (is (= [100 -20 10 5 5 10 -20 100] (subvec s/weights 0 8)))
  (is (= [-20 -50 -2 -2 -2 -2 -50 -20] (subvec s/weights 8 16)))
  (is (= [5 -2 1 0 0 1 -2 5] (subvec s/weights 24 32)))
  (is (= s/weights (vec (rseq s/weights))))
  (is (= [100 -20  10   5   5  10 -20 100
          -20 -50  -2  -2  -2  -2 -50 -20
           10  -2   3   1   1   3  -2  10
            5  -2   1   0   0   1  -2   5
            5  -2   1   0   0   1  -2   5
           10  -2   3   1   1   3  -2  10
          -20 -50  -2  -2  -2  -2 -50 -20
          100 -20  10   5   5  10 -20 100]
         s/weights)))

(deftest game-over-gives-nil
  (let [p (pos ["DD......"] :light)]
    (is (= [] (r/legal-moves S p)))
    (is (nil? (best p)))))

(deftest unknown-rules-get-stone-difference
  (let [p (pos [".LD....." "" "" "..DL...." "..DDD..."] :light)]
    (is (= -3 (stone-difference p)))
    (is (= -3 ((s/evaluator :other) p)))))
