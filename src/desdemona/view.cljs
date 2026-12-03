(ns desdemona.view
  "The page as a pure function of the state: hiccup for Replicant. Every
  handler is an event map for desdemona.logic/step."
  (:require [desdemona.logic :as logic]))

(def ^:private side-name {:dark "Dark" :light "Light"})
(def ^:private kind-name {:human "Human" :computer "Computer"})
(def ^:private other-kind {:human :computer :computer :human})
(def ^:private level-name {:easy "Easy" :medium "Medium" :hard "Hard"})
(def ^:private next-level {:easy :medium :medium :hard :hard :easy})

(defn- stone [game-id i side last?]
  [:div.stone {:replicant/key [game-id i]
               :class [(name side) (when last? "last")]}
   [:div.face.dark]
   [:div.face.light]])

(defn- cell [{:keys [pos game-id last-move show-legal?]} targets i]
  (let [side (get-in pos [:board i])
        target? (contains? targets i)]
    [:button.cell {:replicant/key i
                   :class [(when target? "target")]
                   :on {:click {:type :cell-clicked :cell i}}}
     (when (and target? show-legal?) [:span.dot])
     (when side (stone game-id i side (= i (:cell last-move))))]))

(defn- board [s]
  (let [targets (logic/targets s)]
    (into [:div.board] (map #(cell s targets %)) (range 64))))

(defn- counts [s]
  (let [{:keys [dark light]} (logic/counts s)]
    [:header.counts
     [:span.count.dark (str "Dark: " dark)]
     [:span.count.light (str "Light: " light)]]))

(defn- status [s]
  (let [{:keys [text side]} (logic/status s)]
    [:p.status {:class [(when side (name side))]} text]))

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
