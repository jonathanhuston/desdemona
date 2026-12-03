(ns desdemona.worker
  "The computer's search, off the page's thread. Request: the :think map
  (without :min-ms) as an EDN string. Reply: {:search-id n :move m :depth d
  :nodes n} as an EDN string. A search that throws is left uncaught, so the
  page sees the worker's error event."
  (:require [cljs.reader :as reader]
            [desdemona.rules :as rules]
            [desdemona.search :as search]))

(defn- now-ms [] (.now js/performance))

(defn- reply
  "Search the request's position. The budget's clock starts now; with no
  budget the search runs to the request's :max-depth."
  [{:keys [search-id rules-id pos max-depth budget-ms]}]
  (let [started (now-ms)
        stop? (when budget-ms #(> (- (now-ms) started) budget-ms))
        {:keys [move depth nodes]} (search/best-move (rules/by-id rules-id) pos
                                                     {:evaluate (search/evaluator rules-id)
                                                      :max-depth max-depth
                                                      :stop? stop?
                                                      :order shuffle})]
    {:search-id search-id :move move :depth depth :nodes nodes}))

(defn init []
  (js/self.addEventListener
   "message"
   (fn [e] (js/self.postMessage (pr-str (reply (reader/read-string (.-data e))))))))
