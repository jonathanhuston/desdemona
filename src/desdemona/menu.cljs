(ns desdemona.menu
  "The native Mac menu, inside Tauri only: built once from JavaScript, its
  items dispatch events, and its check marks and Undo follow
  desdemona.logic/menu-state. No game logic here, only the mapping between
  menu items and events. Every call is a promise; a failure is logged and
  recorded in (status), and never stops the game."
  (:require ["@tauri-apps/api/core" :refer [isTauri]]
            ["@tauri-apps/api/menu" :refer [Menu Submenu MenuItem CheckMenuItem PredefinedMenuItem]]))

(defonce ^:private menu
  ;; :status   nil, :not-tauri, :building, :built or an error message
  ;; :items    id → CheckMenuItem or MenuItem, once built
  ;; :current  the latest menu-state given to sync!
  ;; :shown    the menu-state the items were last set to
  (atom {:status nil :items nil :current nil :shown nil}))

(defn status
  "What became of the menu: :not-tauri, :building, :built, or an error."
  []
  (:status @menu))

(defn- failed! [what e]
  (js/console.error (str "Menu: " what " failed:") e)
  (swap! menu assoc :status (str what " failed: " e)))

(def ^:private checks
  "Check items: id → [text, checked? from a menu-state, event from one]."
  (into {}
        (concat
         (for [side [:dark :light] [kind text] [[:human "Human"] [:computer "Computer"]]]
           [(str (name side) "-" (name kind))
            [text
             #(= kind (get-in % [:players side]))
             (constantly {:type :set-player :side side :kind kind})]])
         (for [[level text] [[:easy "Easy"] [:medium "Medium"] [:hard "Hard"]]]
           [(str "level-" (name level))
            [text #(= level (:level %)) (constantly {:type :set-level :level level})]])
         [["show-legal"
           ["Show Legal Moves" :show-legal? #(hash-map :type :set-show-legal
                                                       :value (not (:show-legal? %)))]]])))

(defn- show!
  "Set every check mark and Undo's enabled state to `ms`. Run after a change
  and after every menu action, since a native check item toggles itself
  when clicked, even when it was the one already checked."
  [ms]
  (when-let [items (and ms (:items @menu))]
    (swap! menu assoc :shown ms)
    (doseq [[id [_ checked?]] checks]
      (-> (.setChecked ^js (items id) (boolean (checked? ms)))
          (.catch #(failed! (str "setChecked " id) %))))
    (-> (.setEnabled ^js (items "undo") (boolean (:can-undo? ms)))
        (.catch #(failed! "setEnabled undo" %)))))

(defn sync!
  "Record `ms` (a logic/menu-state) and update the items if it differs from
  what they last showed."
  [ms]
  (swap! menu assoc :current ms)
  (when (not= ms (:shown @menu))
    (show! ms)))

(defn- item [^js make opts]
  (.new make (clj->js opts)))

(defn- predefined
  ([kind] (.new PredefinedMenuItem #js {:item kind}))
  ([kind text] (.new PredefinedMenuItem #js {:item kind :text text})))

(defn- all [ps] (js/Promise.all (into-array ps)))

(defn- build-items [dispatch!]
  (let [ms (:current @menu)
        act (fn [event-of]
              (fn [_]
                (dispatch! (event-of (:current @menu)))
                (show! (:current @menu))))
        check (fn [id accel]
                (let [[text checked? event-of] (checks id)]
                  (item CheckMenuItem (cond-> {:id id :text text
                                               :checked (boolean (and ms (checked? ms)))
                                               :action (act event-of)}
                                        accel (assoc :accelerator accel)))))
        plain (fn [id text accel enabled event]
                (item MenuItem {:id id :text text :accelerator accel :enabled enabled
                                :action (act (constantly event))}))]
    (all [(plain "new-game" "New Game" "CmdOrCtrl+N" true {:type :new-game})
          (plain "undo" "Undo" "CmdOrCtrl+Z" (boolean (:can-undo? ms)) {:type :undo})
          (check "dark-human" nil) (check "dark-computer" nil)
          (check "light-human" nil) (check "light-computer" nil)
          (check "level-easy" nil) (check "level-medium" nil) (check "level-hard" nil)
          (check "show-legal" "CmdOrCtrl+L")])))

(defn- build-menu [[new-game undo dh dc lh lc easy medium hard legal :as made]]
  (swap! menu assoc :items (zipmap ["new-game" "undo" "dark-human" "dark-computer"
                                    "light-human" "light-computer" "level-easy"
                                    "level-medium" "level-hard" "show-legal"]
                                   made))
  (-> (all [(item Submenu {:text "Dark" :items [dh dc]})
            (item Submenu {:text "Light" :items [lh lc]})
            (item Submenu {:text "Level" :items [easy medium hard]})
            ;; Named here: in `tauri dev` the process is called `app`.
            (predefined #js {:About nil} "About Desdemona") (predefined "Hide" "Hide Desdemona")
            (predefined "HideOthers") (predefined "ShowAll") (predefined "Quit" "Quit Desdemona") (predefined "Minimize")
            (predefined "CloseWindow")
            (predefined "Separator") (predefined "Separator") (predefined "Separator")
            (predefined "Separator")])
      (.then (fn [[dark light level about hide others show-all quit minimize close s1 s2 s3 s4]]
               ;; On macOS the first submenu is the app menu, titled by the system.
               (all [(.new Submenu #js {:text "Desdemona"
                                        :items #js [about s1 hide others show-all s2 quit]})
                     (.new Submenu #js {:text "Game"
                                        :items #js [new-game undo s3 dark light level s4 legal]})
                     (.new Submenu #js {:text "Window" :items #js [minimize close]})])))
      (.then #(.new Menu #js {:items %}))))

(defn build!
  "Build the menu and make it the app's, once, and only inside Tauri. Its
  actions call `dispatch!` with events."
  [dispatch!]
  (cond
    (some? (:status @menu)) nil
    (not (isTauri)) (swap! menu assoc :status :not-tauri)
    :else
    (do (swap! menu assoc :status :building)
        (-> (build-items dispatch!)
            (.then build-menu)
            (.then #(.setAsAppMenu ^js %))
            (.then (fn [_]
                     (swap! menu assoc :status :built :shown nil)
                     (show! (:current @menu))))
            (.catch #(failed! "build" %))))))
