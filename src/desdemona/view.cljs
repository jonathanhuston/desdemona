(ns desdemona.view
  "The page as a pure function of the state: hiccup for Replicant. Every
  handler is an event map for desdemona.logic/step."
  (:require [desdemona.logic :as logic]))

(def ^:private side-name {:dark "Dark" :light "Light"})
(def ^:private kind-name {:human "Human" :computer "Computer"})
(def ^:private other-kind {:human :computer :computer :human})
(def ^:private level-name {:easy "Easy" :medium "Medium" :hard "Hard"})
(def ^:private next-level {:easy :medium :medium :hard :hard :easy})

(def flip-step-ms
  "Each flipped stone waits this long per square of distance from the stone
  just placed."
  60)

(def max-flip-distance
  "The distance used for the delay is capped here, so that the last stone
  (6 x 60 ms, then a 400 ms turn) has finished within 760 ms, before the
  computer's reply can land (logic/move-ms, 800 ms)."
  6)

(defn- distance [a b]
  (max (abs (- (quot a 8) (quot b 8))) (abs (- (mod a 8) (mod b 8)))))

(defn flip-delay
  "The transition-delay of the stone on `i`: only stones flipped by the last
  move have one, so undo and New Game turn or replace stones all at once."
  [{:keys [cell flipped]} i]
  (when (some #{i} flipped)
    (str (* flip-step-ms (min max-flip-distance (distance cell i))) "ms")))

(defn- stone [game-id i side last-move]
  (let [delay (when last-move (flip-delay last-move i))]
    [:div.stone (cond-> {:replicant/key [game-id i]
                         :replicant/mounting {:style {:scale "0"}}
                         :class [(name side) (when (= i (:cell last-move)) "last")]}
                  delay (assoc :style {:transition-delay delay}))
     [:div.face.dark]
     [:div.face.light]]))

(defn- label
  "`d3, empty`, `e4, Dark`: files a-h left to right, ranks 8-1 top to bottom."
  [i side]
  (str (nth "abcdefgh" (mod i 8)) (- 8 (quot i 8)) ", " (if side (side-name side) "empty")))

(defn- cell [{:keys [pos game-id last-move show-legal?]} targets i]
  (let [side (get-in pos [:board i])
        target? (contains? targets i)]
    [:button.cell {:replicant/key i
                   :aria-label (label i side)
                   :class [(when target? "target")]
                   :on {:click {:type :cell-clicked :cell i}}}
     (when (and target? show-legal?) [:span.dot])
     (when side (stone game-id i side last-move))]))

(defn- board
  "`hints` is on the board only while legal moves are shown: the pointer and
  hover styling of a target hang off it, so with the dots off nothing gives
  the legal squares away. Targets stay clickable either way."
  [s]
  (let [targets (logic/targets s)]
    (into [:div.board {:class [(when (:show-legal? s) "hints")]}]
          (map #(cell s targets %))
          (range 64))))

(defn- counts [s]
  (let [{:keys [dark light]} (logic/counts s)]
    [:header.counts
     [:span.count.dark (str "Dark: " dark)]
     [:span.count.light (str "Light: " light)]]))

(defn- status [s]
  (let [{:keys [text side]} (logic/status s)]
    [:p.status {:aria-live "polite" :class [(when side (name side))]} text]))

(defn- player-button [s side]
  (let [kind (get-in s [:players side])]
    [:button.switch {:on {:click {:type :set-player :side side :kind (other-kind kind)}}}
     (str (side-name side) ": " (kind-name kind))]))

(defn- controls [s]
  [:footer.controls
   [:div.row
    (player-button s :dark)
    (player-button s :light)
    [:button.switch {:on {:click {:type :set-level :level (next-level (:level s))}}}
     (str "Level: " (level-name (:level s)))]]
   [:div.row
    [:button.undo {:disabled (not (logic/can-undo? s))
                   :on {:click {:type :undo}}}
     "Undo"]
    [:button.new-game {:on {:click {:type :new-game}}}
     "New Game"]]])

(defn view [s]
  [:main.app
   (counts s)
   (board s)
   (status s)
   (controls s)])
