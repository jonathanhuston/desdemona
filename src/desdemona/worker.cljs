(ns desdemona.worker
  "The computer's search, off the page's thread. Request: the :think map
  (without :min-ms) as an EDN string. Reply: {:search-id n :move m} as an
  EDN string. For now a stand-in that plays a random legal move."
  (:require [cljs.reader :as reader]
            [desdemona.rules :as rules]))

(defn- reply [{:keys [search-id rules-id pos]}]
  (let [moves (rules/legal-moves (rules/by-id rules-id) pos)]
    {:search-id search-id :move (when (seq moves) (rand-nth moves))}))

(defn init []
  (js/self.addEventListener
   "message"
   (fn [e] (js/self.postMessage (pr-str (reply (reader/read-string (.-data e))))))))
