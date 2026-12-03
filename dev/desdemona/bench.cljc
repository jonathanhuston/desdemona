(ns desdemona.bench
  "How deep the search gets in a time budget. Not part of npm test.

  JVM:  clojure -Srepro -Sdeps '{:paths [\"src\" \"dev\" \"test\"]}' -M -m desdemona.bench
  node: npx shadow-cljs release bench && node out/bench.js
  WebKit (through the worker): node dev/play.mjs bench"
  (:require [desdemona.boards :as b]
            [desdemona.rules :as r]
            [desdemona.search :as s]))

(defn- now-ms []
  #?(:clj (/ (System/nanoTime) 1e6) :cljs (.now js/performance)))

(def positions
  [["opening" (r/start r/standard)]
   ["midgame" (b/pos-of ["........"
                         "..L....."
                         "..LLLD.."
                         "..DLDD.."
                         "..DDLD.."
                         "...LDL.."
                         "....D..."
                         "........"]
                        :dark)]])

(defn bench
  "Search each position for `budget-ms`; prints and returns one line each."
  [budget-ms round]
  (doall
   (for [[label pos] positions]
     (let [t0 (now-ms)
           stop? #(> (- (now-ms) t0) budget-ms)
           {:keys [move depth nodes]} (s/best-move r/standard pos {:evaluate s/standard-eval
                                                                   :stop? stop?})
           ms (- (now-ms) t0)
           line (str "round " round " " label ": depth " depth ", move " move ", "
                     nodes " nodes in " (Math/round (double ms)) " ms, "
                     (Math/round (double (/ (* 1000 nodes) ms))) " nodes/s")]
       (println line)
       line))))

(defn -main [& _]
  (doseq [round [1 2 3]] (bench 1000 round)))

(defn main [& _] (-main))
