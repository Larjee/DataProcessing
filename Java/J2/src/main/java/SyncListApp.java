import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Часть 2: то же самое, но на ArrayList + Collections.synchronizedList().
 * ArrayList не даёт доступа к узлам, поэтому переставлять можно только
 * содержимое (set/set), а шаг обязан быть атомарным — берём монитор
 * самого списка (synchronized(list)) на время шага. Из-за этого на время
 * задержки внутри шага список оказывается заблокирован целиком.
 *
 * Запуск: java SyncListApp [число_нитей]   (по умолчанию 4)
 */
public class
SyncListApp {

    static final int MAX_LEN = 80;
    static final long STEP_DELAY_MS = 200;
    static final long BETWEEN_DELAY_MS = 200;

    static final AtomicLong totalSteps = new AtomicLong();

    public static void main(String[] args) throws Exception {
        int threadCount = args.length > 0 ? Integer.parseInt(args[0]) : 4;

        List<String> list = Collections.synchronizedList(new ArrayList<>());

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
            } else {
                for (int i = 0; i < line.length(); i += MAX_LEN) {
                    list.add(0, line.substring(i, Math.min(line.length(), i + MAX_LEN)));
                }
            }
        }
    }

    static void sortForever(List<String> list) {
        try {
            while (true) {
                boolean any = false;
                int i = 0;
                while (true) {
                    synchronized (list) {
                        if (i + 1 >= list.size()) {
                            break;
                        }
                        String a = list.get(i);
                        String b = list.get(i + 1);
                        any = true;
                        totalSteps.incrementAndGet();
                        Thread.sleep(STEP_DELAY_MS); //список целиком заблокирован, пока спим тут

                        if (a.compareTo(b) > 0) {
                            list.set(i, b);
                            list.set(i + 1, a);
                        }
                    }
                    Thread.sleep(BETWEEN_DELAY_MS); //монитор уже отпущен
                    i++;
                }
                if (!any) {
                    Thread.sleep(BETWEEN_DELAY_MS);
                }
            }
        } catch (InterruptedException e) {
            //нить остановлена или JVM завершается
        }
    }

    static void printList(List<String> list) {
        int n = 0;
        synchronized (list) {
            for (String s : list) {
                System.out.println((++n) + ": " + s);
            }
        }
        System.out.println("Строк: " + n + ", шагов сортировки сделано всего: " + totalSteps.get());
    }
}
