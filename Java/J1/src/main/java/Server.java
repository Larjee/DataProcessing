import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Server {
    static Selector selector;
    static ExecutorService generators;
    static CertGenerator certGen;

    /// Очередь готовых результатов: пишут нити пула, читает только нить селектора
    static final Queue<Result> ready = new ConcurrentLinkedQueue<>();

    /// Эти две таблицы трогает ТОЛЬКО нить селектора, поэтому обычные HashMap
    static final Map<String, byte[]> done = new HashMap<>();// готовые ключи
    static final Map<String, List<SelectionKey>> pending = new HashMap<>();// кто ждёт генерации

    /// Результат привязан к имени, а не к клиенту. data == null означает ошибку генерации
    record Result(String name, byte[] data) {}


    public static void main(String[] args) throws IOException {
        if (args.length < 4) {
            System.out.println("Usage: java Server <port> <threads> <ca.key> <issuer> [keySize=8192]");
            System.out.println("Example: java Server 8080 4 ca.key \"CN=J1 Test CA\" 2048");
            System.exit(1);
        }
        int port = Integer.parseInt(args[0]);
        int nThreads = Integer.parseInt(args[1]);
        String caKeyPath = args[2];
        String issuer = args[3];
        int keySize = args.length > 4 ? Integer.parseInt(args[4]) : 8192;

        /// Ключ CA читаем при старте: если файла нет, падаем сразу, а не на первом клиенте
        certGen = new CertGenerator(caKeyPath, issuer, keySize);

        selector = Selector.open();
        generators = Executors.newFixedThreadPool(nThreads);

        ///Конфигурируем сервер
        ServerSocketChannel server = ServerSocketChannel.open();
        server.bind(new InetSocketAddress(port));
        server.configureBlocking(false);
        server.register(selector, SelectionKey.OP_ACCEPT);

        log("Listening on port " + port + ", threads=" + nThreads
                + ", keySize=" + keySize + ", issuer=" + issuer);

        while (true) {
            selector.select();
            processReady();
            Iterator<SelectionKey> iterator = selector.selectedKeys().iterator();
            while (iterator.hasNext()) {
                SelectionKey key = iterator.next();
                iterator.remove();

                try {
                    /// Проверим не отменили ли мы ранее ключ
                    if (!key.isValid()) {
                        continue;
                    }
                    /// Обрабатываем приём клиента
                    if (key.isAcceptable()) {
                        handleAccept(key);
                    }
                    /// Обрабатываем чтение с клиента
                    else if (key.isReadable()) {
                        handleRead(key);
                    }
                    /// Обрабатываем запись в клиент
                    else if (key.isWritable()) {
                        handleWrite(key);
                    }
                } catch (IOException e) {
                    log("Client error: " + e.getMessage());
                    close(key);
                }
            }
        }
    }


    static void handleAccept(SelectionKey key) {
        ServerSocketChannel serverChannel = (ServerSocketChannel) key.channel();
        SocketChannel client = null;
        /// Свои ошибки ловим здесь, чтобы общий catch не закрыл серверный сокет
        try {
            client = serverChannel.accept();
            if (client == null) {
                return;
            }
            client.configureBlocking(false);
            client.register(key.selector(), SelectionKey.OP_READ, new ClientState());
            log("Accepted connection from " + client.getRemoteAddress());
        } catch (IOException e) {
            log("Accept failed: " + e.getMessage());
            if (client != null) {
                try {
                    client.close();
                } catch (IOException ignored) {}
            }
        }
    }


    static void handleRead(SelectionKey key) throws IOException {
        SocketChannel clientChannel = (SocketChannel) key.channel();
        ClientState clientState = (ClientState) key.attachment();

        /// Чекаем не ушел ли клиент во время ожидания ключа
        if (clientState.phase == ClientState.Phase.WAITING) {
            ByteBuffer testBuffer = ByteBuffer.allocate(8);
            if (clientChannel.read(testBuffer) == -1) {
                log("Client " + clientState.name + " left before keys were ready");
                close(key);
            }
            return;
        }

        int n = clientChannel.read(clientState.readBuffer);
        if (n == -1) {
            log("Connection closed before name was received");
            close(key);
            return;
        }

        /// Ищем нулевой байт в сообщении клиента
        ByteBuffer b = clientState.readBuffer;
        int pos_b = b.position();
        int nullBytePosition = -1;
        for (int i = 0; i < pos_b; i++) {
            if (b.get(i) == 0) {
                nullBytePosition = i;
                break;
            }
        }

        /// Если буфер уже переполнен, то закрываем соединение
        if (nullBytePosition == -1) {
            if (!b.hasRemaining()) {
                log("Connection " + clientChannel.getRemoteAddress() + " closed because of too long name");
                close(key);
            }
            return;
        }

        /// записываем имя в состояние клиента
        clientState.name = new String(b.array(), 0, nullBytePosition, StandardCharsets.US_ASCII);
        if (clientState.name.isEmpty()) {
            log("Empty name, closing");
            close(key);
            return;
        }

        onNameReceived(key, clientState.name);
    }


    /// Решаем, что делать с пришедшим именем: отдать готовое, встать в очередь или заказать
    static void onNameReceived(SelectionKey key, String name) {
        ClientState st = (ClientState) key.attachment();
        st.phase = ClientState.Phase.WAITING;

        if (done.containsKey(name)) {
            log(name + ": already generated, sending right away");
            startWriting(key, done.get(name));
        }
        else if (pending.containsKey(name)) {
            log(name + ": generation in progress, joining waiters");
            pending.get(name).add(key);
        }
        else {
            log(name + ": new name, sending to generation");
            List<SelectionKey> waiters = new ArrayList<>();
            waiters.add(key);
            pending.put(name, waiters);
            submitGeneration(name);
        }
    }


    /// Начинает отправку одному клиенту. У каждого свой ByteBuffer поверх общего массива,
    /// потому что position у каждого клиента своя
    static void startWriting(SelectionKey key, byte[] data) {
        ClientState st = (ClientState) key.attachment();
        st.writeBuffer = ByteBuffer.wrap(data);
        st.phase = ClientState.Phase.WRITING;
        key.interestOps(SelectionKey.OP_WRITE);
    }


    static void handleWrite(SelectionKey key) throws IOException {
        SocketChannel clientChannel = (SocketChannel) key.channel();
        ClientState clientState = (ClientState) key.attachment();

        int n = clientChannel.write(clientState.writeBuffer);
        log("Written to " + clientState.name + ": " + n + " bytes. Remaining: "
                + clientState.writeBuffer.remaining());

        if (!clientState.writeBuffer.hasRemaining()) {
            log("Answer to " + clientState.name + " sent. Connection closed");
            close(key);
        }
    }


    static void close(SelectionKey key) {
        key.cancel();
        try {
            key.channel().close();
        } catch (IOException ignored) {
        }
    }


    /// Выполняется в нити пула. Про ключи, каналы и таблицы ничего не знает:
    /// кладёт результат в очередь и будит селектор
    static void submitGeneration(String name) {
        generators.submit(() -> {
            byte[] data = null;
            try {
                log("Generation started for " + name);
                long t = System.currentTimeMillis();
                data = certGen.generate(name);
                log("Generation finished for " + name + " in " + (System.currentTimeMillis() - t) + " ms");
            } catch (Exception e) {
                log("Generation failed for " + name + ": " + e);
            }
            /// Даже при ошибке кладём результат, иначе ждущие клиенты повиснут навсегда
            ready.add(new Result(name, data));
            selector.wakeup();
        });
    }


    /// Выполняется в нити селектора после каждого select()
    static void processReady() {
        Result r;
        while ((r = ready.poll()) != null) {
            List<SelectionKey> waiters = pending.remove(r.name());

            if (r.data() == null) {
                log(r.name() + ": generation failed, closing waiters");
                for (SelectionKey k : waiters) {
                    close(k);
                }
                continue;
            }

            done.put(r.name(), r.data());
            log(r.name() + ": keys ready, waiting clients: " + waiters.size());
            for (SelectionKey k : waiters) {
                if (k.isValid()) {
                    startWriting(k, r.data());
                }
            }
        }
    }


    static void log(String msg) {
        System.out.printf("%tT [%s] %s%n", System.currentTimeMillis(), Thread.currentThread().getName(), msg);
    }
}