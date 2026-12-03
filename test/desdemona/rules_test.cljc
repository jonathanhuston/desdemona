(ns desdemona.rules-test
  (:require [clojure.test :refer [deftest is]]
            [desdemona.boards :as b]
            [desdemona.rules :as r]))

(def S r/standard)
(def pos b/pos-of)
(defn play [p move] (r/play S p move))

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

(deftest the-contract-at-its-edges
  (is (nil? (r/play S (r/start S) 64)))     ; off the board
  (is (nil? (r/play S (r/start S) -1)))
  (is (nil? (r/play S (r/start S) nil)))
  (let [ended (pos ["D......." "" "" "" "" "" "" ".......L"] :dark)]
    (is (nil? (r/play S ended :pass))))     ; the game is over
  (let [full (pos (repeat 8 "DDDDLLLL") :dark)]
    (is (= [] (r/legal-moves S full)))
    (is (r/over? S full))))
