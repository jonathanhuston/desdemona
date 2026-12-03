(ns desdemona.logic
  "The whole behaviour of the app as one pure function: (step state event)
  returns [state' effects]. No clocks, no threads, no storage: the shell
  feeds events in and carries the effects out, in order. Time is an effect
  too ([:after ms event]).

  State: :rules-id :pos :players :level :show-legal? :history :last-move
  :notice :thinking? :search-id :turn-id :game-id.

  - :history is a vector of {:pos p :last-move m}, oldest first: every
    position the game has left, passes included.
  - :notice is nil, {:kind :pass :side s} or {:kind :failed :side s}.
  - :search-id rises on every search request and every cancel; :turn-id
    whenever the position is replaced; :game-id on New Game. A reply or
    timer carrying any other id is dropped."
  (:require [desdemona.rules :as r]))

(def default-prefs
  {:players {:dark :human :light :computer} :level :hard :show-legal? true})

(def levels
  {:easy {:max-depth 2} :medium {:max-depth 4} :hard {:budget-ms 1000}})

(def default-rules-id
  "The rules every game is played by; a variant is selected here."
  :standard)

(def pass-ms 2000)
(def move-ms 800)

(def ^:private sides #{:dark :light})
(def ^:private kinds #{:human :computer})

(defn sanitize-prefs
  "Prefs from anything read back from storage; each setting that is missing
  or bad falls back to its default on its own."
  [x]
  (let [x (if (map? x) x {})
        players (if (map? (:players x)) (:players x) {})
        player (fn [side]
                 (let [k (get players side)]
                   (if (kinds k) k (get-in default-prefs [:players side]))))
        level (:level x)
        show (:show-legal? x)]
    {:players {:dark (player :dark) :light (player :light)}
     :level (if (contains? levels level) level (:level default-prefs))
     :show-legal? (if (boolean? show) show (:show-legal? default-prefs))}))

(defn init
  "A state from sanitised prefs. Emits nothing: follow it with
  {:type :new-game} to start the turn flow."
  [prefs]
  {:rules-id default-rules-id
   :pos (r/start (r/by-id default-rules-id))
   :players (:players prefs)
   :level (:level prefs)
   :show-legal? (:show-legal? prefs)
   :history []
   :last-move nil
   :notice nil
   :thinking? false
   :search-id 0
   :turn-id 0
   :game-id 0})

;; ---------------------------------------------------------------- queries

(defn- rules [s] (r/by-id (:rules-id s)))
(defn- to-move [s] (get-in s [:pos :to-move]))
(defn- legal [s] (r/legal-moves (rules s) (:pos s)))
(defn- computer? [s side] (= :computer (get-in s [:players side])))
(defn- pass-notice? [s] (= :pass (:kind (:notice s))))
(defn- side-name [side] (if (= side :dark) "Dark" "Light"))

(defn prefs [s] (select-keys s [:players :level :show-legal?]))
(defn counts [s] (r/score (rules s) (:pos s)))
(defn over? [s] (r/over? (rules s) (:pos s)))

(defn- real-human-move?
  "True when a human is to move in `pos` and has a cell to play."
  [s pos]
  (and (not (computer? s (:to-move pos)))
       (number? (first (r/legal-moves (rules s) pos)))))

(defn- undo-index
  "The index in :history of the most recent position in which a human had a
  real move; nil when there is none or both sides are Computer."
  [s]
  (when-not (every? #(computer? s %) sides)
    (let [h (:history s)]
      (last (filter #(real-human-move? s (:pos (h %))) (range (count h)))))))

(defn can-undo? [s] (some? (undo-index s)))

(defn targets
  "The cells a human may click now."
  [s]
  (if (and (not (computer? s (to-move s)))
           (not (pass-notice? s))
           (not (:thinking? s)))
    (into #{} (filter number?) (legal s))
    #{}))

(defn status [s]
  (let [side (to-move s)
        {kind :kind n-side :side} (:notice s)]
    (cond
      (over? s)
      (let [{:keys [dark light]} (counts s)]
        (cond
          (> dark light) {:text (str "Dark wins " dark " to " light) :side :dark}
          (> light dark) {:text (str "Light wins " light " to " dark) :side :light}
          :else {:text (str "It's a tie, " dark " all") :side nil}))

      (= kind :pass)
      {:text (str (side-name n-side) " has no move and must pass") :side n-side}

      (= kind :failed)
      {:text (str "The computer failed to move. " (side-name n-side) " is now Human.")
       :side n-side}

      (computer? s side) {:text (str (side-name side) " is thinking...") :side side}
      :else {:text (str (side-name side) "'s turn") :side side})))

(defn menu-state [s]
  (assoc (prefs s) :can-undo? (can-undo? s)))

;; ---------------------------------------------------------------- [state effects] steps

(defn- cancel-search
  "Invalidate a running search, emitting one :cancel-search; nothing when
  no search is running."
  [[s fx :as sf]]
  (if (:thinking? s)
    [(-> s (update :search-id inc) (assoc :thinking? false))
     (conj fx [:cancel-search])]
    sf))

(defn- think
  "Ask for the side to move's computer move at the current level. Clears a
  :failed notice, which would no longer be true."
  [[s fx]]
  (let [id (inc (:search-id s))
        {:keys [max-depth budget-ms]} (levels (:level s))]
    [(assoc s :search-id id :thinking? true :notice nil)
     (conj fx [:think {:search-id id :rules-id (:rules-id s) :pos (:pos s)
                       :max-depth max-depth :budget-ms budget-ms :min-ms move-ms}])]))

(defn- replace-position
  "The turn flow, used after every replacement of the position: raise
  :turn-id, clear :notice and :thinking?, then: game over → nothing; only a
  pass → the pass notice and its timer; a computer to move → a search (which
  sets :thinking? again); else wait."
  [[s fx] pos last-move]
  (let [s (-> s
              (assoc :pos pos :last-move last-move :notice nil :thinking? false)
              (update :turn-id inc))
        moves (legal s)]
    (cond
      (empty? moves) [s fx]
      (= [:pass] moves) [(assoc s :notice {:kind :pass :side (to-move s)})
                         (conj fx [:after pass-ms {:type :timer :turn-id (:turn-id s)}])]
      (computer? s (to-move s)) (think [s fx])
      :else [s fx])))

(defn- advance
  "Leave the current position for `pos`, recording it in :history."
  [[s fx] pos last-move]
  (replace-position [(update s :history conj {:pos (:pos s) :last-move (:last-move s)}) fx]
                    pos last-move))

(defn- play-cell
  "Play a legal cell for the side to move."
  [[s _ :as sf] cell]
  (let [before (get-in s [:pos :board])
        pos (r/play (rules s) (:pos s) cell)
        after (:board pos)
        flipped (filterv #(and (not= % cell) (some? (before %)) (not= (before %) (after %)))
                         (range 64))]
    (advance sf pos {:cell cell :side (to-move s) :flipped flipped})))

(defn- fail-search
  "The side being searched becomes Human, and the change is saved."
  [s]
  (let [side (to-move s)
        s (-> s
              (assoc-in [:players side] :human)
              (assoc :thinking? false :notice {:kind :failed :side side}))]
    [s [[:save-prefs (prefs s)]]]))

(defn- current-search? [s id]
  (and (:thinking? s) (= id (:search-id s))))

;; ---------------------------------------------------------------- events

(defmulti step
  "[state event] → [state' effects]."
  (fn [_ event] (:type event)))

(defmethod step :default [s _] [s []])

(defmethod step :new-game [s _]
  (let [[s fx] (cancel-search [s []])]
    (replace-position [(-> s (update :game-id inc) (assoc :history [])) fx]
                      (r/start (rules s)) nil)))

(defmethod step :cell-clicked [s {:keys [cell]}]
  (if (contains? (targets s) cell)
    (play-cell [s []] cell)
    [s []]))

(defmethod step :computer-move [s {:keys [search-id move]}]
  (cond
    (not (current-search? s search-id)) [s []]
    (and (number? move) (some #{move} (legal s))) (play-cell [s []] move)
    :else (fail-search s)))

(defmethod step :search-failed [s {:keys [search-id]}]
  (if (current-search? s search-id)
    (fail-search s)
    [s []]))

(defmethod step :timer [s {:keys [turn-id]}]
  (if (and (= turn-id (:turn-id s)) (pass-notice? s))
    (advance [s []] (r/play (rules s) (:pos s) :pass) nil)
    [s []]))

(defmethod step :set-player [s {:keys [side kind]}]
  (if (or (not (sides side)) (not (kinds kind)) (= kind (get-in s [:players side])))
    [s []]
    (let [s (assoc-in s [:players side] kind)
          moving? (= side (to-move s))
          [s fx] (cond
                   (and moving? (= kind :human))
                   (cancel-search [s []])

                   (and moving? (not (pass-notice? s)) (not (over? s)))
                   (think [s []])

                   :else [s []])]
      [s (conj fx [:save-prefs (prefs s)])])))

(defmethod step :set-level [s {:keys [level]}]
  (if (and (contains? levels level) (not= level (:level s)))
    (let [s (assoc s :level level)] [s [[:save-prefs (prefs s)]]])
    [s []]))

(defmethod step :set-show-legal [s {:keys [value]}]
  (if (and (boolean? value) (not= value (:show-legal? s)))
    (let [s (assoc s :show-legal? value)] [s [[:save-prefs (prefs s)]]])
    [s []]))

(defmethod step :undo [s _]
  (if-let [i (undo-index s)]
    (let [{:keys [pos]} ((:history s) i)
          [s fx] (cancel-search [s []])]
      (replace-position [(assoc s :history (subvec (:history s) 0 i)) fx] pos nil))
    [s []]))
