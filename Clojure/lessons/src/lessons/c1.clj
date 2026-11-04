(ns lessons.c1)

(defn perm
  [alphabet, n]
  (if (neg? n)
    '()
    (let [letters (reduce (fn [acc, letter]
                            (if (empty? (filter #(= letter %) acc))
                              (conj acc letter)
                              acc))
                          [] alphabet)]
      (map second
           (reduce (fn [words, _]
                     (reduce (fn [acc, extensions]
                               (reduce conj acc extensions))
                             []
                             (map (fn [[previous, word]]
                                    (map (fn [letter] (list letter (str word letter)))
                                         (remove #(= previous %) letters)))
                                  words)))
                   '((nil "")) (range n))))))
