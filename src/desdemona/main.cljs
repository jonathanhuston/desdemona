(ns desdemona.main
  "The only impure part of the page: holds the state, renders it, feeds
  events to desdemona.logic/step and carries out the effects it returns."
  (:require [cljs.reader :as reader]
            [desdemona.logic :as logic]
            [desdemona.view :as view]
            [replicant.dom :as r]))

(defonce ^:private state (atom (logic/init (logic/sanitize-prefs nil))))

(defonce ^:private search
  ;; The worker, made on the first :think and dropped on :cancel-search, and
  ;; the searches posted to it: search-id → {:posted-at ms :min-ms ms :timer id}.
  (atom {:worker nil :pending {}}))

(declare dispatch!)

(defn- render! []
  (r/render (js/document.getElementById "app") (view/view @state)))

;; ---------------------------------------------------------------- the worker

(defn- stop-worker!
  "Terminate the worker and clear every reply timer still waiting."
  []
  (let [{:keys [worker pending]} @search]
    (some-> worker .terminate)
    (doseq [{:keys [timer]} (vals pending)]
      (some-> timer js/clearTimeout))
    (reset! search {:worker nil :pending {}})))

(defn- deliver-reply!
  "Hand a reply to logic no sooner than :min-ms after its request was posted;
  a reply for a search no longer pending is dropped."
  [{:keys [search-id move]}]
  (when-let [{:keys [posted-at min-ms]} (get-in @search [:pending search-id])]
    (let [wait (max 0 (- (+ posted-at min-ms) (js/Date.now)))
          timer (js/setTimeout
                 (fn []
                   (swap! search update :pending dissoc search-id)
                   (dispatch! {:type :computer-move :search-id search-id :move move}))
                 wait)]
      (swap! search assoc-in [:pending search-id :timer] timer))))

(defn- worker-failed! []
  (let [ids (keys (:pending @search))]
    (stop-worker!)
    (doseq [id ids]
      (dispatch! {:type :search-failed :search-id id}))))

(defn- start-worker! []
  (let [w (js/Worker. "/js/worker.js")]
    (.addEventListener w "message" #(deliver-reply! (reader/read-string (.-data %))))
    (.addEventListener w "error" (fn [e] (.preventDefault e) (worker-failed!)))
    (swap! search assoc :worker w)
    w))

(defn- think!
  "Post a search. If the worker cannot be made or posted to, the search is
  reported as failed, on a later tick so that dispatch! is not re-entered in
  the middle of an effect list."
  [{:keys [search-id min-ms] :as request}]
  (try
    (let [w (or (:worker @search) (start-worker!))]
      (swap! search assoc-in [:pending search-id] {:posted-at (js/Date.now) :min-ms min-ms})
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
      :save-prefs nil)
    (catch :default e
      (js/console.error (str "Effect " kind " failed:") e))))

(defn dispatch!
  "Step the state with `event`, store and render the result, then run its
  effects in order. Effects that dispatch again do so later (a timer or a
  worker reply), each from the state stored by then."
  [event]
  (let [[s fx] (logic/step @state event)]
    (reset! state s)
    (render!)
    (run! run-effect! fx)))

(defn load!
  "Merge `m` over the state and render it, running no effects. For dev
  tools and screenshots."
  [m]
  (swap! state merge m)
  (render!))

(defn ^:dev/after-load after-load []
  (render!))

(defn init []
  (r/set-dispatch! (fn [_ event] (dispatch! event)))
  (dispatch! {:type :new-game}))
