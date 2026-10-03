import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Часть 1: свой односвязный список, у каждого узла свой замок.
 * Запуск: java OwnListApp [число_нитей]   (по умолчанию 4)
 */
public class OwnListApp {

    static final int MAX_LEN = 80;
    static final long STEP_DELAY_MS = 200;
    static final long BETWEEN_DELAY_MS = 200;

    static final AtomicLong totalSteps = new AtomicLong();

    public static void main(String[] args) throws Exception {
        int threadCount = args.length > 0 ? Integer.parseInt(args[0]) : 4;

        SortedList list = new SortedList();

        for (int i = 0; i < threadCount; i++) {
            Thread sorter = new Thread(() -> sortForever(list));
            sorter.setDaemon(true);
            sorter.start();
        }

        long startTime = System.nanoTime();

        System.out.println("Вводите строки. Пустая строка — показать список.");
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        String line;
        while ((line = in.readLine()) != null) {
            if (line.isEmpty()) {
                printList(list);
                long endTime = System.nanoTime();
                System.out.printf("Прошло времени: %d нс\n", endTime - startTime);
            }
            else {
                for (int i = 0; i < line.length(); i += MAX_LEN) {
                    list.addFirst(line.substring(i, Math.min(line.length(), i + MAX_LEN)));
                }
            }
        }
    }

    static void sortForever(SortedList list) {
        try {
            while (true) {
                long steps = list.bubblePass();
                totalSteps.addAndGet(steps);
                if (steps == 0) {
                    Thread.sleep(BETWEEN_DELAY_MS);//список пуст или из одного элемента
                }
            }
        }
        catch (InterruptedException e) {
            //тупо выходим
        }
    }

    static void printList(Iterable<String> list) {
        int n = 0;
        for (String s : list) {
            System.out.println((n + 1) + ": " + s);
            n++;
        }
        System.out.println("Строк: " + n + ", шагов сортировки сделано всего: " + totalSteps.get());
    }

    /**
     * Односвязный список. У каждого узла свой замок.
     */
    static class SortedList implements Iterable<String> {

        static class Node {
            String value;
            Node next;
            final ReentrantLock lock = new ReentrantLock();
            Node(String value) { this.value = value; }
        }

        final Node head = new Node(null); // фиктивный узел, значения не несёт

        void addFirst(String value) {
            Node node = new Node(value);
            head.lock.lock();
            try {
                node.next = head.next;
                head.next = node;
            } finally {
                head.lock.unlock();
            }
        }

        /** Один проход пузырька по всему списку. Возвращает число сделанных шагов. */
        long bubblePass() throws InterruptedException {
            head.lock.lock();
            Node left = head;
            Node right = left.next;
            if (right == null) {
                head.lock.unlock();
                return 0;
            }
            right.lock.lock();

            long steps = 0;
            while (right.next != null) {
                Node lookAhead = right.next;
                lookAhead.lock.lock();

                steps++;
                Thread.sleep(STEP_DELAY_MS);//держим все 3 замка (left, right, lookAhead)

                if (right.value.compareTo(lookAhead.value) > 0) {
                    //до:    left -> right -> lookAhead -> ...
                    //после: left -> lookAhead -> right -> ...
                    left.next = lookAhead;
                    right.next = lookAhead.next;
                    lookAhead.next = right;

                    left.lock.unlock();
                    left = lookAhead;//замок на lookAhead уже держим, просто переименовали
                }
                else {
                    left.lock.unlock();
                    left = right;
                    right = lookAhead;//сдвигаем пару на один узел вперёд
                }

                Thread.sleep(BETWEEN_DELAY_MS);
            }

            left.lock.unlock();
            right.lock.unlock();
            return steps;
        }

        @Override
        public Iterator<String> iterator() {
            return new Iterator<String>() {
                Node cur = head;
                { cur.lock.lock(); }

                public boolean hasNext() {
                    if (cur.next == null) {
                        cur.lock.unlock();
                        return false;
                    }
                    return true;
                }

                public String next() {
                    Node n = cur.next;
                    if (n == null) throw new NoSuchElementException();
                    n.lock.lock();//сначала берём следующий узел
                    cur.lock.unlock();//потом отпускаем текущий
                    cur = n;
                    return n.value;
                }
            };
        }
    }
}
