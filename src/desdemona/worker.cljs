(ns desdemona.worker
  "Throwaway worker for the scaffold: answers every message with \"pong\".")

(defn init []
  (js/self.addEventListener "message" (fn [_] (js/self.postMessage "pong"))))
