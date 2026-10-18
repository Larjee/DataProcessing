import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Каждый путь забирает себе ровно одна нить (visited.add — атомарная заявка),
 * родитель join-ит нити своих потомков. Значит, когда завершилась нить корня,
 * завершился и весь обход.
 *
 * Запуск: java SpiderApp [http://localhost:8080]
 */
public class SpiderApp {

    static final String DEFAULT_BASE_URL = "http://localhost:8080";
    static final int MAX_ATTEMPTS = 3;
    static final long RETRY_DELAY_MS = 500;
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);//сервер думает до 12 с, берём с запасом

    static final Set<String> visited = ConcurrentHashMap.newKeySet();
    static final Queue<String> messages = new ConcurrentLinkedQueue<>();
    static final AtomicInteger requests = new AtomicInteger();
    static final AtomicInteger failed = new AtomicInteger();

    static String baseUrl;
    static HttpClient http;

    public static void main(String[] args) throws Exception {
        baseUrl = args.length > 0 ? args[0] : DEFAULT_BASE_URL;
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }

        http = HttpClient.newBuilder()
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        System.err.println("Обходим " + baseUrl + ", начиная с /");
        long startTime = System.nanoTime();

        visited.add("/");
        walker("/").join();//ждём только корень — остальных держат их родители

        long endTime = System.nanoTime();

        List<String> sorted = new ArrayList<>(messages);
        Collections.sort(sorted);//лексикографический порядок, как просит задание
        for (String message : sorted) {
            System.out.println(message);
        }

        System.err.printf("Сообщений: %d, путей: %d, запросов: %d, неудачных: %d%n",
                sorted.size(), visited.size(), requests.get(), failed.get());
        System.err.printf("Прошло времени: %.1f с%n", (endTime - startTime) / 1e9);
    }

    /** Поднимает виртуальную нить на один путь. */
    static Thread walker(String path) {
        return Thread.ofVirtual().name("spider" + path).start(() -> walk(path));
    }

    static void walk(String path) {
        String body = fetch(path);
        if (body == null) {
            failed.incrementAndGet();
            return;
        }

        Object parsed;
        try {
            parsed = Json.parse(body);
        }
        catch (RuntimeException e) {
            System.err.println(path + ": не разобрали ответ (" + e.getMessage() + ")");
            failed.incrementAndGet();
            return;
        }

        if (!(parsed instanceof Map<?, ?> object)) {
            System.err.println(path + ": в ответе не объект");
            failed.incrementAndGet();
            return;
        }

        Object message = object.get("message");
        if (message instanceof String text) {
            messages.add(text);
        }

        List<Thread> children = new ArrayList<>();
        if (object.get("successors") instanceof List<?> successors) {
            for (Object successor : successors) {
                if (!(successor instanceof String raw)) {
                    continue;
                }
                String next = raw.startsWith("/") ? raw : "/" + raw;
                if (visited.add(next)) {//путь наш — больше его никто не возьмёт
                    children.add(walker(next));
                }
            }
        }

        for (Thread child : children) {
            try {
                child.join();
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** GET по пути с повторами. Возвращает тело ответа или null, если так и не вышло. */
    static String fetch(String path) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                HttpRequest request = HttpRequest.newBuilder(uri(path))
                        .GET()
                        .timeout(REQUEST_TIMEOUT)
                        .header("Accept", "application/json")
                        .build();

                requests.incrementAndGet();
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

                if (response.statusCode() == 200) {
                    return response.body();
                }
                System.err.println(path + ": код " + response.statusCode() + ", попытка " + attempt);
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
            catch (Exception e) {
                System.err.println(path + ": " + e + ", попытка " + attempt);
            }

            try {
                Thread.sleep(RETRY_DELAY_MS);
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }

    /** Склеивает базовый адрес с путём; конструктор URI сам экранирует всё лишнее. */
    static URI uri(String path) throws Exception {
        URI base = URI.create(baseUrl);
        return new URI(base.getScheme(), null, base.getHost(), base.getPort(), path, null, null);
    }

    /**
     * Минимальный разборщик JSON: объект -> Map, массив -> List, строка -> String,
     * число -> Double, true/false -> Boolean, null -> null. Своего больше ничего не надо,
     * а тащить зависимость ради двух полей незачем.
     */
    static class Json {

        final String src;
        int pos;

        Json(String src) { this.src = src; }

        static Object parse(String text) {
            Json json = new Json(text);
            json.skipSpaces();
            Object value = json.readValue();
            json.skipSpaces();
            if (json.pos != json.src.length()) {
                throw new IllegalArgumentException("мусор после значения на позиции " + json.pos);
            }
            return value;
        }

        Object readValue() {
            char c = peek();
            switch (c) {
                case '{': return readObject();
                case '[': return readArray();
                case '"': return readString();
                case 't': expect("true"); return Boolean.TRUE;
                case 'f': expect("false"); return Boolean.FALSE;
                case 'n': expect("null"); return null;
                default: return readNumber();
            }
        }

        Map<String, Object> readObject() {
            Map<String, Object> result = new LinkedHashMap<>();
            pos++;//'{'
            skipSpaces();
            if (peek() == '}') {
                pos++;
                return result;
            }
            while (true) {
                skipSpaces();
                String key = readString();
                skipSpaces();
                if (next() != ':') {
                    throw new IllegalArgumentException("ждали ':' на позиции " + (pos - 1));
                }
                skipSpaces();
                result.put(key, readValue());
                skipSpaces();
                char c = next();
                if (c == '}') {
                    return result;
                }
                if (c != ',') {
                    throw new IllegalArgumentException("ждали ',' или '}' на позиции " + (pos - 1));
                }
            }
        }

        List<Object> readArray() {
            List<Object> result = new ArrayList<>();
            pos++;//'['
            skipSpaces();
            if (peek() == ']') {
                pos++;
                return result;
            }
            while (true) {
                skipSpaces();
                result.add(readValue());
                skipSpaces();
                char c = next();
                if (c == ']') {
                    return result;
                }
                if (c != ',') {
                    throw new IllegalArgumentException("ждали ',' или ']' на позиции " + (pos - 1));
                }
            }
        }

        String readString() {
            if (next() != '"') {
                throw new IllegalArgumentException("ждали строку на позиции " + (pos - 1));
            }
            StringBuilder sb = new StringBuilder();
            while (true) {
                char c = next();
                if (c == '"') {
                    return sb.toString();
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                char escaped = next();
                switch (escaped) {
                    case '"', '\\', '/' -> sb.append(escaped);
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                        pos += 4;
                    }
                    default -> throw new IllegalArgumentException("плохой escape \\" + escaped);
                }
            }
        }

        Double readNumber() {
            int from = pos;
            while (pos < src.length() && "+-.eE0123456789".indexOf(src.charAt(pos)) >= 0) {
                pos++;
            }
            if (from == pos) {
                throw new IllegalArgumentException("не значение на позиции " + pos);
            }
            return Double.valueOf(src.substring(from, pos));
        }

        void expect(String word) {
            if (!src.startsWith(word, pos)) {
                throw new IllegalArgumentException("ждали '" + word + "' на позиции " + pos);
            }
            pos += word.length();
        }

        void skipSpaces() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) {
                pos++;
            }
        }

        char peek() {
            if (pos >= src.length()) {
                throw new IllegalArgumentException("ответ оборвался");
            }
            return src.charAt(pos);
        }

        char next() {
            char c = peek();
            pos++;
            return c;
        }
    }
}
