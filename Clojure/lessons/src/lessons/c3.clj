(ns lessons.c3)

(defn pfilter
  ([pred, l]
   (pfilter pred l 32))
  ([pred, l, block-size]
   (when-not (pos-int? block-size)
     (throw (IllegalArgumentException. "Block size must be a positive integer")))
   (let [workers (max 2 (.availableProcessors (Runtime/getRuntime))),
         batches (partition-all workers (partition-all block-size l))]
     (letfn [(step [batches, jobs]
               (lazy-seq
                 (if-let [jobs (seq jobs)]
                   (concat @(first jobs) (step batches (rest jobs)))
                   (when-let [batches (seq batches)]
                     (step (rest batches)
                           (mapv (fn [block] (future (filterv pred block)))
                                 (first batches)))))))]
       (step batches nil)))))

(defn benchmark-filter
  []
  (let [pred (fn [x]
               (loop [n 120000, value (long x)]
                 (if (zero? n)
                   (even? value)
                   (recur (dec n)
                          (bit-xor n (Long/rotateLeft
                                       (unchecked-multiply value 31) 7)))))),
        l (range 1536)]
    (into [] (filter pred) (take 64 l))
    (println "filter")
    (let [serial (time (into [] (filter pred) l))]
      (println "pfilter")
      (let [parallel (time (into [] (pfilter pred l)))]
        (println "Equal:" (= serial parallel))))))

(defn -main
  [& _]
  (try
    (benchmark-filter)
    (finally
      (shutdown-agents))))
