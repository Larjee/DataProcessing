(ns lessons.c2)

(defn- sieve
  [n, composites]
  (lazy-seq
    (loop [n n, composites composites]
      (if-let [steps (composites n)]
        (recur (+' n 2)
               (reduce (fn [acc, step]
                         (update acc (+' n step) conj step))
                       (dissoc composites n) steps))
        (cons n (sieve (+' n 2)
                       (assoc composites (*' n n) (list (*' 2 n)))))))))

(def primes
  (cons 2 (sieve 3 {})))
