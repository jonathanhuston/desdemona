(ns desdemona.dev
  "Dev-build preload: window.desdemona.load(edn) merges a state map over the
  current state and re-renders without running effects;
  window.desdemona.dispatch(edn) dispatches an event.

  Preloads go into the shared module, which the worker loads too, so this
  does nothing without a window. It does not require desdemona.main (that
  would pull the page into the shared module, and so into the worker): it
  calls main's public dispatch! and load! through their namespace object,
  which exists once main.js has loaded."
  (:require [cljs.reader :as reader]))

(defn- main-fn [f]
  (fn [edn] (f (reader/read-string edn)) nil))

(when (exists? js/window)
  (set! (.-desdemona js/window)
        #js {:dispatch (main-fn #(js/desdemona.main.dispatch_BANG_ %))
             :load     (main-fn #(js/desdemona.main.load_BANG_ %))}))
