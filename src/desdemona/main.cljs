(ns desdemona.main
  "With desdemona.menu, one of the two impure parts of the page: holds the
  state, renders it, feeds events to desdemona.logic/step and carries out
  the effects it returns."
  (:require [cljs.reader :as reader]
            [desdemona.logic :as logic]
            [desdemona.menu :as menu]
            [desdemona.view :as view]
            [replicant.dom :as r]))

;; ---------------------------------------------------------------- saved settings

(def ^:private prefs-key "desdemona.prefs")

(defonce ^:private storage-warned? (atom false))

(defn- storage-failed!
  "Log a storage problem, the first one only: the defaults carry on."
  [message e]
  (when-not @storage-warned?
    (reset! storage-warned? true)
    (js/console.warn message e)))

(defn- read-prefs
  "The saved prefs, sanitised; anything unreadable gives the defaults. Also
  drops the two keys the scaffold once wrote."
  []
  (try
    (doseq [k ["desdemona.launches" "desdemona.worker"]]
      (.removeItem js/localStorage k))
    (logic/sanitize-prefs (some-> (.getItem js/localStorage prefs-key) reader/read-string))
    (catch :default e
      (storage-failed! "Settings could not be read; using the defaults." e)
      (logic/sanitize-prefs nil))))

(defn- save-prefs! [prefs]
  (try
    (.setItem js/localStorage prefs-key (pr-str prefs))
    (catch :default e
      (storage-failed! "Settings could not be saved." e))))

(defonce ^:private state (atom (logic/init (read-prefs))))

(defonce ^:private search
  ;; The worker, made on the first :think and dropped on :cancel-search, and
  ;; the searches posted to it: search-id → {:posted-at ms :min-ms ms
  ;; :watchdog id :timer id}. :watchdog runs until the reply arrives; :timer
  ;; then holds the reply back until :min-ms has passed.
  (atom {:worker nil :pending {}}))

(declare dispatch!)

(defn- render! []
  (r/render (js/document.getElementById "app") (view/view @state)))

;; ---------------------------------------------------------------- the worker

(defn- stop-worker!
  "Terminate the worker and clear every timer still waiting."
  []
  (let [{:keys [worker pending]} @search]
    (some-> worker .terminate)
    (doseq [{:keys [timer watchdog]} (vals pending)]
      (some-> timer js/clearTimeout)
      (some-> watchdog js/clearTimeout))
    (reset! search {:worker nil :pending {}})))

(defn- deliver-reply!
  "Hand a reply to logic no sooner than :min-ms after its request was posted;
  a reply for a search no longer pending is dropped."
  [{:keys [search-id move]}]
  (when-let [{:keys [posted-at min-ms watchdog]} (get-in @search [:pending search-id])]
    (some-> watchdog js/clearTimeout)
    (let [wait (max 0 (- (+ posted-at min-ms) (js/Date.now)))
          timer (js/setTimeout
                 (fn []
                   (swap! search update :pending dissoc search-id)
                   (dispatch! {:type :computer-move :search-id search-id :move move}))
                 wait)]
      (swap! search update-in [:pending search-id] assoc :timer timer :watchdog nil))))

(defn- worker-failed! []
  (let [ids (keys (:pending @search))]
    (stop-worker!)
    (doseq [id ids]
      (dispatch! {:type :search-failed :search-id id}))))

(defn- on-reply!
  "A reply that cannot be read is a failed worker."
  [data]
  (let [reply (try (reader/read-string data) (catch :default _ nil))]
    (if (map? reply)
      (deliver-reply! reply)
      (do (js/console.error "Unreadable reply from the search:" data)
          (worker-failed!)))))

(defn- start-worker! []
  (let [w (js/Worker. "/js/worker.js")]
    (.addEventListener w "message" #(on-reply! (.-data %)))
    (.addEventListener w "error" (fn [e] (.preventDefault e) (worker-failed!)))
    (swap! search assoc :worker w)
    w))

(defn- think!
  "Post a search. If the worker cannot be made or posted to, the search is
  reported as failed, on a later tick so that dispatch! is not re-entered in
  the middle of an effect list."
  [{:keys [search-id min-ms budget-ms] :as request}]
  (try
    (let [w (or (:worker @search) (start-worker!))
          ;; No reply by the budget + 5 s: the worker is stuck.
          watchdog (js/setTimeout
                    #(when (get-in @search [:pending search-id :watchdog])
                       (js/console.error "The search did not answer in time.")
                       (worker-failed!))
                    (+ (or budget-ms 0) 5000))]
      (swap! search assoc-in [:pending search-id]
             {:posted-at (js/Date.now) :min-ms min-ms :watchdog watchdog})
      (.postMessage w (pr-str (dissoc request :min-ms))))
    (catch :default e
      (js/console.error "Could not start the search:" e)
      (stop-worker!)
      (js/setTimeout #(dispatch! {:type :search-failed :search-id search-id}) 0))))

;; ---------------------------------------------------------------- effects

(defn- run-effect!
  "Run one effect. A failure is logged and does not stop the effects after it."
  [[kind & args]]
  (try
    (case kind
      :think (think! (first args))
      :cancel-search (stop-worker!)
      :after (let [[ms event] args] (js/setTimeout #(dispatch! event) ms))
      :save-prefs (save-prefs! (first args)))
    (catch :default e
      (js/console.error (str "Effect " kind " failed:") e))))

(defn dispatch!
  "Step the state with `event`, store and render the result, then run its
  effects in order. Effects that dispatch again do so later (a timer or a
  worker reply), each from the state stored by then."
  [event]
  (let [[s fx] (logic/step @state event)]
    (reset! state s)
    ;; A throw in rendering or in the menu must not keep the effects from
    ;; running: a search not posted would leave the game stuck.
    (try (render!)
         (catch :default e (js/console.error "Rendering failed:" e)))
    (try (menu/sync! (logic/menu-state s))
         (catch :default e (js/console.error "The menu could not be updated:" e)))
    (run! run-effect! fx)))

(defn load!
  "Merge `m` over the state and render it, running no effects. For dev
  tools and screenshots."
  [m]
  (swap! state merge m)
  (render!)
  (menu/sync! (logic/menu-state @state)))

;; ---------------------------------------------------------------- keys

(defn- key-event
  "The event for a plain N, U or L; nil for anything else, for any key with
  Cmd, Ctrl or Alt (those belong to the menu), for a key held down and
  repeating, and while typing in a field."
  [e]
  (when-not (or (.-metaKey e) (.-ctrlKey e) (.-altKey e) (.-repeat e)
                (#{"INPUT" "TEXTAREA" "SELECT"} (some-> (.-target e) .-tagName)))
    (case (some-> (.-key e) .toLowerCase)
      "n" {:type :new-game}
      "u" {:type :undo}
      "l" {:type :set-show-legal :value (not (:show-legal? @state))}
      nil)))

(defonce ^:private keys-installed
  ;; One listener for the page's life; it calls through the var, so a hot
  ;; reload's key-event is the one used.
  (atom false))

(defn- install-keys! []
  (when-not @keys-installed
    (reset! keys-installed true)
    ;; A key that maps to an event is cancelled, so the Mac window does not
    ;; treat it as unhandled and beep; every other key keeps its default.
    (.addEventListener js/window "keydown"
                       (fn [e]
                         (when-let [event (key-event e)]
                           (.preventDefault e)
                           (dispatch! event))))))

(defn ^:dev/after-load after-load []
  (render!))

(defn init []
  (r/set-dispatch! (fn [_ event] (dispatch! event)))
  (install-keys!)
  (try (menu/build! #(dispatch! %))
       (catch :default e (js/console.error "The menu could not be built:" e)))
  (dispatch! {:type :new-game}))
