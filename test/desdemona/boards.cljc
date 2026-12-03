(ns desdemona.boards
  "Test and dev helper: build positions from picture rows.")

(defn- cell [ch]
  (case ch \D :dark \L :light nil))

(defn- row-cells [row]
  (let [cs (mapv cell (take 8 row))]
    (into cs (repeat (- 8 (count cs)) nil))))

(defn pos-of
  "A position from up to 8 row strings of D, L and . (shorter rows and
  fewer rows are padded with empty cells), with `to-move` to play."
  [rows to-move]
  (let [rows (concat rows (repeat (- 8 (count rows)) ""))]
    {:board   (into [] (mapcat row-cells) (take 8 rows))
     :to-move to-move}))
