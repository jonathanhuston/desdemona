(ns desdemona.main
  "Throwaway scaffold page: proves Replicant, the worker, localStorage and
  (inside Tauri) the menu. Replaced by the real game in a later task."
  (:require ["@tauri-apps/api/core" :refer [isTauri]]
            ["@tauri-apps/api/menu" :refer [Menu Submenu MenuItem PredefinedMenuItem]]
            [replicant.dom :as r]))

(defonce state (atom {:tauri?   false
                      :worker   "waiting"
                      :launches 0
                      :menu     nil}))

(defn view [{:keys [tauri? worker launches menu]}]
  [:main
   [:p "hello"]
   [:p (str "tauri: " (if tauri? "yes" "no"))]
   [:p (str "worker: " worker)]
   [:p (str "launches: " launches)]
   (when menu [:p (str "menu: " menu)])])

(defn render! [s]
  (r/render (js/document.getElementById "app") (view s)))

(defn count-launch! []
  (let [n (inc (or (parse-long (or (js/localStorage.getItem "desdemona.launches") "")) 0))]
    (js/localStorage.setItem "desdemona.launches" (str n))
    n))

(defn- worker-said! [reply]
  ;; Also kept in localStorage so the packaged app's answer can be read from disk.
  (js/localStorage.setItem "desdemona.worker" reply)
  (swap! state assoc :worker reply))

(defn start-worker! []
  (let [w (js/Worker. "/js/worker.js")]
    (.addEventListener w "message" #(worker-said! (.-data %)))
    (.addEventListener w "error" #(worker-said! (str "error " (.-message %))))
    (.postMessage w "ping")))

(defn build-menu! []
  (-> (js/Promise.all
       #js [(PredefinedMenuItem.new #js {:item #js {:About nil}})
            (PredefinedMenuItem.new #js {:item "Quit"})
            (MenuItem.new #js {:id          "new-game"
                               :text        "New Game"
                               :accelerator "CmdOrCtrl+N"
                               :action      #(swap! state assoc :menu "new-game")})])
      (.then (fn [[about quit new-game]]
               (js/Promise.all
                #js [(Submenu.new #js {:text "Desdemona" :items #js [about quit]})
                     (Submenu.new #js {:text "Game" :items #js [new-game]})])))
      (.then (fn [submenus] (Menu.new #js {:items submenus})))
      (.then (fn [^js menu] (.setAsAppMenu menu)))
      (.then #(swap! state assoc :menu "built"))
      (.catch #(swap! state assoc :menu (str "error " %)))))

(defn init []
  (add-watch state ::render (fn [_ _ _ s] (render! s)))
  (swap! state assoc :tauri? (isTauri) :launches (count-launch!))
  (start-worker!)
  (when (isTauri) (build-menu!)))
