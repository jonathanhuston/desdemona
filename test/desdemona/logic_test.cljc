(ns desdemona.logic-test
  (:require [clojure.test :refer [deftest is testing]]
            [desdemona.boards :as b]
            [desdemona.logic :as l]
            [desdemona.rules :as r]))

(def S r/standard)

(defn run
  "Fold `step` over the events; [final-state all-effects]."
  [state & events]
  (reduce (fn [[s fx] e] (let [[s' fx'] (l/step s e)] [s' (into fx fx')]))
          [state []] events))

(defn fx-of [fx kind] (filterv #(= kind (first %)) fx))

(defn game [players & [prefs]]
  (first (run (l/init (assoc (or prefs l/default-prefs) :players players))
              {:type :new-game})))

(def hh (game {:dark :human :light :human}))
(def hc (game {:dark :human :light :computer}))
(def cc (game {:dark :computer :light :computer}))

(defn at
  "Put a test position in place. Valid only when the side to move, and
  whether the state waits for a human or is thinking, stay the same."
  [pos state]
  (assoc state :pos pos))

(defn click [cell] {:type :cell-clicked :cell cell})
(defn reply [s move] {:type :computer-move :search-id (:search-id s) :move move})
(defn timer [s] {:type :timer :turn-id (:turn-id s)})
(def undo-ev {:type :undo})
(defn a-move [s] (first (r/legal-moves S (:pos s))))

(def pass-pos (b/pos-of ["DL......" "" "DL......"] :dark))
(def twice-pos (b/pos-of ["DL......" "" "DL......" "" "DL......"] :dark))
(def wipe-pos (b/pos-of ["DL......"] :dark))
(def tie-pos (b/pos-of ["DL......" "" "" "" "" "" "" ".....LLL"] :dark))
(def ahead-pos (b/pos-of ["DL......" "" "" "" "" "" "" "....LLLL"] :dark))

(deftest init-shape
  (is (= {:rules-id :standard :pos (r/start S) :players {:dark :human :light :computer}
          :level :hard :show-legal? true :history [] :last-move nil :notice nil
          :thinking? false :search-id 0 :turn-id 0 :game-id 0}
         (l/init l/default-prefs)))
  (is (= l/default-prefs (l/prefs (l/init l/default-prefs)))))

(deftest new-game-human-first                   ; Review Focus —
  (let [[s fx] (run (l/init l/default-prefs) {:type :new-game})]
    (is (empty? (fx-of fx :think)))
    (is (= #{19 26 37 44} (l/targets s)))
    (is (= {:text "Dark's turn" :side :dark} (l/status s)))
    (is (= 1 (:game-id s)))
    (is (= {:dark 2 :light 2} (l/counts s))))
  (testing "Dark as Computer: :new-game starts the first search"
    (let [[s fx] (run (l/init (assoc-in l/default-prefs [:players :dark] :computer))
                      {:type :new-game})]
      (is (= 1 (count (fx-of fx :think))))
      (is (:thinking? s))
      (is (= {:text "Dark is thinking..." :side :dark} (l/status s))))))

(deftest human-move-then-computer-thinks        ; Review Focus —
  (let [[s fx] (run hc (click 19))]
    (is (= :dark (get-in s [:pos :board 27])))
    (is (= {:cell 19 :side :dark :flipped [27]} (:last-move s)))
    (is (= (inc (:search-id hc)) (:search-id s)))
    (is (= [[:think {:search-id (:search-id s) :rules-id :standard :pos (:pos s)
                     :max-depth nil :budget-ms 1000 :min-ms 800}]]
           (fx-of fx :think)))
    (is (= 1 (count fx)))
    (is (:thinking? s))
    (is (= {:text "Light is thinking..." :side :light} (l/status s)))
    (is (= [{:pos (:pos hc) :last-move nil}] (:history s)))
    (is (= #{} (l/targets s)))))

(deftest levels-shape-the-think                 ; Review Focus —
  (doseq [[level depth budget] [[:easy 2 nil] [:medium 4 nil] [:hard nil 1000]]]
    (let [s0 (game {:dark :human :light :computer} (assoc l/default-prefs :level level))
          [_ fx] (run s0 (click 19))
          [[_ t]] (fx-of fx :think)]
      (is (= depth (:max-depth t)))
      (is (= budget (:budget-ms t)))
      (is (= 800 (:min-ms t)))))
  (testing ":set-level mid-search does not restart it; it applies from the next search"
    (let [[s1] (run hc (click 19))
          [s2 fx2] (run s1 {:type :set-level :level :easy})]
      (is (= [[:save-prefs (assoc l/default-prefs :level :easy)]] fx2))
      (is (= (:search-id s1) (:search-id s2)))
      (is (:thinking? s2))
      (let [[s3] (run s2 (reply s2 (a-move s2)))
            [_ fx4] (run s3 (click (a-move s3)))
            [[_ t]] (fx-of fx4 :think)]
        (is (= 2 (:max-depth t)))
        (is (nil? (:budget-ms t)))))))

(deftest computer-reply-is-applied              ; Review Focus —
  (let [[s1] (run hc (click 19))
        m (a-move s1)
        [s2 fx] (run s1 (reply s1 m))]
    (is (= (r/play S (:pos s1) m) (:pos s2)))
    (is (false? (:thinking? s2)))
    (is (= (inc (:turn-id s1)) (:turn-id s2)))
    (is (= {:cell m :side :light} (select-keys (:last-move s2) [:cell :side])))
    (is (= [] fx))
    (is (= {:text "Dark's turn" :side :dark} (l/status s2)))))

(deftest stale-reply-is-dropped                 ; Review Focus 1
  (let [[s1] (run hc (click 19))
        live (reply s1 (a-move s1))
        failed {:type :search-failed :search-id (:search-id s1)}]
    (testing "an old :search-id"
      (is (= [s1 []] (l/step s1 (update live :search-id dec))))
      (is (= [s1 []] (l/step s1 (update failed :search-id dec)))))
    (doseq [e [{:type :new-game} {:type :set-player :side :light :kind :human} undo-ev]]
      (testing (str "after " e)
        (let [[s2] (run s1 e)]
          (is (= [s2 []] (l/step s2 live)))
          (is (= [s2 []] (l/step s2 failed))))))))

(deftest illegal-reply-is-a-failure             ; Review Focus 1
  (let [[s1] (run hc (click 19))
        [s2 fx] (run s1 (reply s1 0))]
    (is (= :human (get-in s2 [:players :light])))
    (is (= {:kind :failed :side :light} (:notice s2)))
    (is (false? (:thinking? s2)))
    (is (= (:pos s1) (:pos s2)))
    (is (= [[:save-prefs {:players {:dark :human :light :human} :level :hard :show-legal? true}]] fx))
    (is (= {:text "The computer failed to move. Light is now Human." :side :light} (l/status s2)))
    (testing "a second reply for the same search is dropped"
      (is (= [s2 []] (l/step s2 (reply s1 (a-move s1))))))
    (testing ":search-failed and a :pass reply fail the same way"
      (is (= [s2 fx] (l/step s1 {:type :search-failed :search-id (:search-id s1)})))
      (is (= [s2 fx] (l/step s1 (reply s1 :pass)))))
    (testing "the status says so until the next move, which a human now makes"
      (is (seq (l/targets s2)))
      (let [[s3] (run s2 (click (a-move s2)))]
        (is (nil? (:notice s3)))
        (is (= {:text "Dark's turn" :side :dark} (l/status s3)))))))

(deftest pass-is-announced-then-played          ; Review Focus 3
  (let [[s1 fx1] (run (at pass-pos hh) (click 2))]
    (is (= {:kind :pass :side :light} (:notice s1)))
    (is (= [[:after 2000 {:type :timer :turn-id (:turn-id s1)}]] fx1))
    (is (= {:text "Light has no move and must pass" :side :light} (l/status s1)))
    (is (= #{} (l/targets s1)))
    (testing "the timer alone plays the pass for a human: no click"
      (let [[s2 fx2] (run s1 (timer s1))]
        (is (= :dark (get-in s2 [:pos :to-move])))
        (is (nil? (:notice s2)))
        (is (nil? (:last-move s2)))
        (is (= [] fx2))
        (is (= #{18} (l/targets s2)))
        (let [[s3 fx3] (run s2 (click 18))]
          (is (l/over? s3))
          (is (= {:text "Dark wins 6 to 0" :side :dark} (l/status s3)))
          (is (= [] fx3)))))))

(deftest computer-passer-gets-no-think          ; Review Focus 3
  (let [s0 (at pass-pos cc)
        [s1 fx1] (run s0 (reply s0 2))]
    (is (empty? (fx-of fx1 :think)))
    (is (= [[:after 2000 {:type :timer :turn-id (:turn-id s1)}]] fx1))
    (is (false? (:thinking? s1)))
    (is (= {:text "Light has no move and must pass" :side :light} (l/status s1)))
    (let [[s2 fx2] (run s1 (timer s1))
          thinks (fx-of fx2 :think)]
      (is (= 1 (count thinks)))
      (is (= 1 (count fx2)))
      (is (= :dark (get-in (second (first thinks)) [:pos :to-move])))
      (is (:thinking? s2)))))

(deftest same-side-passes-twice                 ; Review Focus 3
  (let [[s1 fx1] (run (at twice-pos hh) (click 2))
        [s2] (run s1 (timer s1))
        [s3 fx3] (run s2 (click 18))
        [s4] (run s3 (timer s3))
        [s5 fx5] (run s4 (click 34))]
    (is (= {:kind :pass :side :light} (:notice s1)))
    (is (= 1 (count (fx-of fx1 :after))))
    (is (= #{18 34} (l/targets s2)))
    (is (= {:kind :pass :side :light} (:notice s3)))
    (is (= [[:after 2000 {:type :timer :turn-id (:turn-id s3)}]] fx3))
    (testing "the first notice's timer cannot play the second pass"
      (is (= [s3 []] (l/step s3 (timer s1)))))
    (is (= :dark (get-in s4 [:pos :to-move])))
    (is (nil? (:notice s4)))
    (is (l/over? s5))
    (is (= {:text "Dark wins 9 to 0" :side :dark} (l/status s5)))
    (is (= [] fx5))))

(deftest stale-timer-plays-nothing              ; Review Focus 2
  (let [[s1] (run (at pass-pos hh) (click 2))
        t (timer s1)]
    (doseq [e [{:type :new-game} undo-ev]]
      (testing (str "after " e)
        (let [[s2 fx2] (run s1 e)]
          (is (nil? (:notice s2)))
          (is (= [] fx2))
          (is (= [s2 []] (l/step s2 t))))))))

(deftest endings                                ; Review Focus 4
  (doseq [[p status] [[wipe-pos {:text "Dark wins 3 to 0" :side :dark}]
                      [tie-pos {:text "It's a tie, 3 all" :side nil}]
                      [ahead-pos {:text "Light wins 4 to 3" :side :light}]]]
    (testing (:text status)
      (let [[s fx] (run (at p hc) (click 2))]
        (is (l/over? s))
        (is (= status (l/status s)))
        (is (= [] fx))
        (is (= #{} (l/targets s)))
        (is (false? (:thinking? s))))
      (testing "with both sides Computer: no :think and no :after"
        (let [s0 (at p cc)
              [s fx] (run s0 (reply s0 2))]
          (is (= status (l/status s)))
          (is (= [] fx))
          (is (false? (:thinking? s))))))))

(deftest clicks-that-do-nothing                 ; Review Focus 6
  (let [[thinking] (run hc (click 19))
        [notice] (run (at pass-pos hh) (click 2))
        [ended] (run (at wipe-pos hh) (click 2))]
    (doseq [[label s cell] [["occupied" hc 27]
                            ["flips nothing" hc 0]
                            ["while thinking" thinking (a-move thinking)]
                            ["during a notice" notice 18]
                            ["on a computer's turn" cc 19]
                            ["after the end" ended 3]
                            ["off the board" hh 64]
                            ["no cell" hh nil]]]
      (testing label
        (is (= [s []] (l/step s (click cell))))))))

(deftest switching-players                      ; Review Focus 5
  (testing "to Computer on its own turn: one :think, one :save-prefs"
    (let [[s fx] (run hh {:type :set-player :side :dark :kind :computer})]
      (is (= 1 (count (fx-of fx :think))))
      (is (= [[:save-prefs {:players {:dark :computer :light :human} :level :hard :show-legal? true}]]
             (fx-of fx :save-prefs)))
      (is (= 2 (count fx)))
      (is (:thinking? s))))
  (testing "to Computer on the other side's turn: :save-prefs only"
    (let [[s fx] (run hh {:type :set-player :side :light :kind :computer})]
      (is (= [[:save-prefs (l/prefs s)]] fx))
      (is (false? (:thinking? s)))))
  (testing "to Human while it thinks"
    (let [[s1] (run hc (click 19))
          [s2 fx] (run s1 {:type :set-player :side :light :kind :human})]
      (is (= [[:cancel-search]
              [:save-prefs {:players {:dark :human :light :human} :level :hard :show-legal? true}]]
             fx))
      (is (false? (:thinking? s2)))
      (is (= (inc (:search-id s1)) (:search-id s2)))
      (is (= {:text "Light's turn" :side :light} (l/status s2)))
      (is (seq (l/targets s2)))))
  (testing "during a notice: :save-prefs only"
    (let [[s1] (run (at pass-pos hh) (click 2))]
      (doseq [side [:dark :light]]
        (let [[s2 fx] (run s1 {:type :set-player :side side :kind :computer})]
          (is (= [[:save-prefs (l/prefs s2)]] fx))
          (is (= (:notice s1) (:notice s2)))))
      (testing "and the new Computer is asked once the pass is played"
        (let [[s2] (run s1 {:type :set-player :side :dark :kind :computer})
              [_ fx3] (run s2 (timer s2))]
          (is (= 1 (count (fx-of fx3 :think))))))))
  (testing "after the end: :save-prefs only"
    (let [[ended] (run (at wipe-pos hh) (click 2))]
      (doseq [side [:dark :light]]
        (let [[s fx] (run ended {:type :set-player :side side :kind :computer})]
          (is (= [[:save-prefs (l/prefs s)]] fx))))))
  (testing "after a failed search, back to Computer: it is asked again"
    (let [[s1] (run hc (click 19))
          [s2] (run s1 (reply s1 0))
          [s3 fx] (run s2 {:type :set-player :side :light :kind :computer})]
      (is (= 1 (count (fx-of fx :think))))
      (is (nil? (:notice s3)))
      (is (= {:text "Light is thinking..." :side :light} (l/status s3)))))
  (testing "the same value again, or a bad one: nothing"
    (is (= [hc []] (l/step hc {:type :set-player :side :dark :kind :human})))
    (is (= [hc []] (l/step hc {:type :set-player :side :blue :kind :human})))
    (is (= [hc []] (l/step hc {:type :set-player :side :dark :kind :robot})))))

(deftest new-game-mid-search                    ; Review Focus 7
  (let [id (:search-id cc)
        [s fx] (run cc {:type :new-game})]
    (is (= [:cancel-search] (first fx)))
    (is (= 1 (count (fx-of fx :cancel-search))))
    (is (= 1 (count (fx-of fx :think))))
    (let [[[_ request]] (fx-of fx :think)]
      (is (= (:search-id s) (:search-id request)))
      (is (= (:pos s) (:pos request))))
    (is (= (inc (:game-id cc)) (:game-id s)))
    (is (= [s []] (l/step s {:type :computer-move :search-id id :move 19}))))
  (testing "with no search running: no :cancel-search"
    (is (= [] (second (run hh {:type :new-game})))))
  (testing "mid-game: back to the opening"
    (let [[s1] (run hh (click 19))
          [s2] (run s1 {:type :new-game})]
      (is (= (r/start S) (:pos s2)))
      (is (= [] (:history s2)))
      (is (nil? (:last-move s2)))
      (is (= (inc (:turn-id s1)) (:turn-id s2))))))

(deftest undo                                   ; Review Focus 10
  (testing "Human v Computer: back past the computer's reply to the opening"
    (let [[s1] (run hc (click 19))
          [s2] (run s1 (reply s1 (a-move s1)))
          [s3 fx3] (run s2 undo-ev)]
      (is (l/can-undo? s2))
      (is (= (r/start S) (:pos s3)))
      (is (= :dark (get-in s3 [:pos :to-move])))
      (is (nil? (:last-move s3)))
      (is (= [] fx3))
      (is (= (inc (:turn-id s2)) (:turn-id s3)))
      (is (not (l/can-undo? s3)))
      (testing "nothing earlier: no change"
        (is (= [s3 []] (l/step s3 undo-ev))))))
  (testing "while thinking: one :cancel-search and the position before the click"
    (let [[s1] (run hc (click 19))
          [s2 fx] (run s1 undo-ev)]
      (is (= [[:cancel-search]] fx))
      (is (= (:pos hc) (:pos s2)))
      (is (false? (:thinking? s2)))
      (is (= (inc (:search-id s1)) (:search-id s2)))))
  (testing "Human v Human: back one move"
    (let [[s1] (run hh (click 19))
          [s2] (run s1 (click (a-move s1)))
          [s3] (run s2 undo-ev)]
      (is (= (:pos s1) (:pos s3)))
      (is (= [{:pos (:pos hh) :last-move nil}] (:history s3)))))
  (testing "Computer v Computer, or nothing to undo: nothing"
    (let [[s1] (run cc (reply cc 19))]
      (is (not (l/can-undo? s1)))
      (is (= [s1 []] (l/step s1 undo-ev))))
    (is (= [hh []] (l/step hh undo-ev))))
  (testing "history holds no human decision: nothing"
    (let [ch (game {:dark :computer :light :human})
          [s1] (run ch (reply ch (a-move ch)))]
      (is (= 1 (count (:history s1))))
      (is (= :light (get-in s1 [:pos :to-move])))
      (is (not (l/can-undo? s1)))
      (is (= [s1 []] (l/step s1 undo-ev)))))
  (testing "across a pass it lands on a position with a real move"
    (let [[s1] (run (at pass-pos hh) (click 2))
          [s2] (run s1 (timer s1))
          [s3 fx] (run s2 undo-ev)]
      (is (= 2 (count (:history s2))))
      (is (= pass-pos (:pos s3)))
      (is (= [] (:history s3)))
      (is (= [] fx))
      (is (= #{2 18} (l/targets s3)))))
  (testing "after the end"
    (let [[ended] (run (at wipe-pos hh) (click 2))
          [s fx] (run ended undo-ev)]
      (is (= [] fx))
      (is (= wipe-pos (:pos s)))
      (is (not (l/over? s))))))

(deftest prefs                                  ; Review Focus 10
  (doseq [x [nil "junk" {:level :godlike} {:players {:dark :robot}} {:players "x" :show-legal? 1}]]
    (is (= l/default-prefs (l/sanitize-prefs x))))
  (is (= {:players {:dark :computer :light :computer} :level :hard :show-legal? true}
         (l/sanitize-prefs {:players {:dark :computer :light :robot} :level :godlike})))
  (is (= {:players {:dark :human :light :computer} :level :easy :show-legal? false}
         (l/sanitize-prefs {:level :easy :show-legal? false})))
  (let [good {:players {:dark :computer :light :human} :level :medium :show-legal? false}]
    (is (= good (l/sanitize-prefs good))))
  (testing ":set-level emits :save-prefs only on a change"
    (let [[s fx] (run hc {:type :set-level :level :easy})]
      (is (= :easy (:level s)))
      (is (= [[:save-prefs (assoc l/default-prefs :level :easy)]] fx)))
    (is (= [hc []] (l/step hc {:type :set-level :level :hard})))
    (is (= [hc []] (l/step hc {:type :set-level :level :godlike}))))
  (testing ":set-show-legal emits :save-prefs only on a change, and leaves targets alone"
    (let [[s fx] (run hc {:type :set-show-legal :value false})]
      (is (false? (:show-legal? s)))
      (is (= [[:save-prefs (assoc l/default-prefs :show-legal? false)]] fx))
      (is (= (l/targets hc) (l/targets s)))
      (is (= #{19 26 37 44} (l/targets s))))
    (is (= [hc []] (l/step hc {:type :set-show-legal :value true})))
    (is (= [hc []] (l/step hc {:type :set-show-legal :value "no"}))))
  (testing "menu-state"
    (is (= {:players {:dark :human :light :computer} :level :hard :show-legal? true :can-undo? false}
           (l/menu-state hc)))))

(deftest unknown-event-does-nothing
  (is (= [hc []] (l/step hc {:type :no-such-event})))
  (is (= [hc []] (l/step hc {}))))
