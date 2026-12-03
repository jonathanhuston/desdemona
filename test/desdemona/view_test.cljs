(ns desdemona.view-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [desdemona.boards :refer [pos-of]]
            [desdemona.logic :as logic]
            [desdemona.view :as view]))

;; ---------------------------------------------------------------- hiccup walking

(defn- node?
  [x]
  (and (vector? x) (keyword? (first x))))

(defn- parse-node
  "A hiccup vector as {:tag :classes :attrs :children}; classes come from both
  the tag keyword (:div.a.b) and :class (string or collection)."
  [[tag & more]]
  (let [[tag-name & tag-classes] (str/split (name tag) #"\.")
        attrs (when (map? (first more)) (first more))
        children (if attrs (rest more) more)
        attr-class (:class attrs)
        attr-classes (cond (nil? attr-class) []
                           (string? attr-class) (str/split attr-class #"\s+")
                           :else (map name (remove nil? attr-class)))]
    {:tag (keyword tag-name)
     :classes (set (concat tag-classes attr-classes))
     :attrs attrs
     :children (letfn [(flat [xs] (mapcat #(if (seq? %) (flat %) [%]) xs))]
                 (remove nil? (flat children)))}))

(defn- nodes
  "Every element in the tree, depth first, parsed."
  [h]
  (when (node? h)
    (let [n (parse-node h)]
      (cons n (mapcat nodes (:children n))))))

(defn- select [h tag & classes]
  (filter #(and (or (nil? tag) (= tag (:tag %)))
                (every? (:classes %) classes))
          (nodes h)))

(defn- text [n]
  (apply str (map #(cond (string? %) % (node? %) (text (parse-node %)) :else "")
                  (:children n))))

;; ---------------------------------------------------------------- states

(def started
  (first (logic/step (logic/init logic/default-prefs) {:type :new-game})))

;; ---------------------------------------------------------------- tests

(deftest opening-structure
  (let [h (view/view started)]
    (is (= :main (:tag (first (nodes h)))))
    (is (contains? (:classes (first (nodes h))) "app"))
    (testing "counts, board, status, controls, top to bottom"
      (is (= [[:header "counts"] [:div "board"] [:p "status"] [:footer "controls"]]
             (map (fn [n] [(:tag n) (some #{"counts" "board" "status" "controls"} (:classes n))])
                  (map parse-node (:children (first (nodes h))))))))
    (testing "64 cells, in index order"
      (let [cells (select h :button "cell")]
        (is (= 64 (count cells)))
        (is (= (range 64) (map #(get-in % [:attrs :replicant/key]) cells)))))
    (is (= 4 (count (select h nil "stone"))))
    (is (= 2 (count (select h nil "stone" "dark"))))
    (is (= 2 (count (select h nil "stone" "light"))))
    (is (= 4 (count (select h :span "dot"))))
    (is (= #{19 26 37 44}
           (set (map #(get-in % [:attrs :replicant/key]) (select h :button "cell" "target")))))))

(deftest stones-carry-two-faces-and-a-game-key
  (let [h (view/view started)
        stone (first (select h :div "stone"))]
    (is (= [(:game-id started) 27] (get-in stone [:attrs :replicant/key])))
    (is (= [#{"face" "dark"} #{"face" "light"}]
           (map (comp :classes parse-node) (:children stone))))))

(deftest no-dots-when-legal-moves-hidden
  (let [h (view/view (assoc started :show-legal? false))]
    (is (= 0 (count (select h nil "dot"))))
    (testing "targets stay clickable"
      (is (= 4 (count (select h :button "cell" "target")))))
    (testing "the board gives no hint: no pointer or hover styling without the class"
      (is (= 1 (count (select h :div "board"))))
      (is (= 0 (count (select h :div "board" "hints")))))))

(deftest the-board-hints-when-legal-moves-shown
  (is (= 1 (count (select (view/view started) :div "board" "hints")))))

(deftest cell-handler-is-an-event-map
  (let [cell (nth (select (view/view started) :button "cell") 19)]
    (is (= {:type :cell-clicked :cell 19} (get-in cell [:attrs :on :click])))))

(deftest status-and-counts
  (let [h (view/view started)
        [status] (select h :p "status")]
    (is (= #{"status" "dark"} (:classes status)))
    (is (= "Dark's turn" (text status)))
    (is (= ["Dark: 2" "Light: 2"] (map text (select h :span "count"))))
    (is (= [#{"count" "dark"} #{"count" "light"}] (map :classes (select h :span "count")))))
  (testing "a tie names no side"
    (let [s (assoc started :pos (pos-of ["DDDDLLLL"] :dark))
          [status] (select (view/view s) :p "status")]
      (is (= "It's a tie, 4 all" (text status)))
      (is (= #{"status"} (:classes status))))))

(deftest last-move-is-marked
  (let [[s] (logic/step started {:type :cell-clicked :cell 19})
        h (view/view s)
        last-stones (select h :div "stone" "last")]
    (is (= 1 (count last-stones)))
    (is (= [(:game-id s) 19] (get-in (first last-stones) [:attrs :replicant/key])))))

(deftest controls
  (let [h (view/view started)
        buttons (into {} (map (juxt text identity))
                      (remove #(contains? (:classes %) "cell") (select h :button)))]
    (is (= #{"Dark: Human" "Light: Computer" "Level: Hard" "Undo" "New Game"}
           (set (keys buttons))))
    (is (= {:type :set-player :side :dark :kind :computer}
           (get-in buttons ["Dark: Human" :attrs :on :click])))
    (is (= {:type :set-player :side :light :kind :human}
           (get-in buttons ["Light: Computer" :attrs :on :click])))
    (is (= {:type :set-level :level :easy}
           (get-in buttons ["Level: Hard" :attrs :on :click])))
    (is (= {:type :new-game} (get-in buttons ["New Game" :attrs :on :click])))
    (is (= {:type :undo} (get-in buttons ["Undo" :attrs :on :click])))
    (testing "Undo is disabled at the start"
      (is (true? (get-in buttons ["Undo" :attrs :disabled]))))
    (testing "level cycles Easy, Medium, Hard"
      (let [label (fn [level]
                    (->> (select (view/view (assoc started :level level)) :button)
                         (map text)
                         (filter #(str/starts-with? % "Level"))
                         first))]
        (is (= ["Level: Easy" "Level: Medium"] (map label [:easy :medium])))))))

(deftest undo-enabled-after-a-human-move-and-reply
  (let [[s1] (logic/step started {:type :cell-clicked :cell 19})
        [s2] (logic/step s1 {:type :computer-move :search-id (:search-id s1) :move 18})
        [undo] (filter #(= "Undo" (text %)) (select (view/view s2) :button))]
    (is (logic/can-undo? s2))
    (is (false? (get-in undo [:attrs :disabled])))))

;; ---------------------------------------------------------------- polish

(defn- stone-at [h i]
  (first (filter #(= i (second (get-in % [:attrs :replicant/key]))) (select h :div "stone"))))

(defn- delay-of [stone]
  (get-in stone [:attrs :style :transition-delay]))

(deftest flipped-stones-turn-in-sequence
  (let [[s] (logic/step started {:type :cell-clicked :cell 19})
        h (view/view s)]
    (testing "the stone on 27 is one away from 19, so it turns after 60 ms"
      (is (= [27] (get-in s [:last-move :flipped])))
      (is (= "60ms" (delay-of (stone-at h 27)))))
    (testing "the stone just placed is marked last and has no delay"
      (is (contains? (:classes (stone-at h 19)) "last"))
      (is (nil? (delay-of (stone-at h 19)))))
    (testing "stones that did not flip have no delay"
      (is (nil? (delay-of (stone-at h 28))))
      (is (nil? (delay-of (stone-at h 35)))))))

(deftest delay-is-the-larger-distance-and-capped
  (let [s (assoc started
                 :pos (pos-of ["D.D....." "........" "..L....." "........"
                               "........" "........" "........" ".......D"] :light)
                 :last-move {:cell 0 :side :dark :flipped [2 18 63]})
        h (view/view s)]
    (is (= "120ms" (delay-of (stone-at h 2))) "two columns away")
    (is (= "120ms" (delay-of (stone-at h 18))) "two rows and two columns away")
    (is (= "360ms" (delay-of (stone-at h 63))) "distance 7 is capped at 6"))
  (testing "no :last-move, no delay (undo, New Game)"
    (is (every? nil? (map delay-of (select (view/view started) :div "stone"))))))

(deftest new-stones-scale-in
  (let [stone (stone-at (view/view started) 27)]
    (is (= {:style {:scale "0"}} (get-in stone [:attrs :replicant/mounting])))))

(deftest cells-are-labelled
  (let [cells (vec (select (view/view started) :button "cell"))
        label #(get-in (cells %) [:attrs :aria-label])]
    (is (= "a8, empty" (label 0)))
    (is (= "h8, empty" (label 7)))
    (is (= "d6, empty" (label 19)))
    (is (= "d5, Light" (label 27)))
    (is (= "e5, Dark" (label 28)))
    (is (= "h1, empty" (label 63)))))

(deftest status-is-announced
  (let [[status] (select (view/view started) :p "status")]
    (is (= "polite" (get-in status [:attrs :aria-live])))))
