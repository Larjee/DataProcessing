import java.io.*;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.bouncycastle.cert.X509v3CertificateBuilder;

public class Server {
    static Selector selector;
    static ExecutorService generators;
    static final Queue<Result> ready = new ConcurrentLinkedQueue<>();

    record Result(SelectionKey key, byte[] data) {}


    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        int nThreads = args.length > 1 ? Integer.parseInt(args[1]) : 8;

        selector = Selector.open();
        generators = Executors.newFixedThreadPool(nThreads);

        ///Конфигурируем сервер
        ServerSocketChannel server= ServerSocketChannel.open();
        server.bind(new InetSocketAddress(port));
        server.configureBlocking(false);
        server.register(selector, SelectionKey.OP_ACCEPT, new ClientState());


        while (true) {
            selector.select();
            processReady();
            Iterator<SelectionKey> iterator = selector.selectedKeys().iterator();
            while(iterator.hasNext()) {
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
                    System.out.println(e.getMessage());
                    close(key);
                }
            }
        }
    }


    static void handleAccept(SelectionKey key) throws IOException {
        ServerSocketChannel clientChannel = (ServerSocketChannel)key.channel();
        SocketChannel client = clientChannel.accept();
        if(client == null) {
            return;
        }
        client.configureBlocking(false);
        client.register(key.selector(), SelectionKey.OP_READ,  new ClientState());
        System.out.println("\nAccepted connection from " + client.getRemoteAddress());
    }


    static void handleRead(SelectionKey key) throws IOException {
        SocketChannel clientChannel = (SocketChannel)key.channel();
        ClientState clientState = (ClientState)key.attachment();

        /// Чекаем не ушел ли клиент во время ожидания ключа
        if(clientState.phase == ClientState.Phase.WAITING) {
            ByteBuffer testBuffer = ByteBuffer.allocate(8);
            if(clientChannel.read(testBuffer) == -1){
                System.out.println("Client " + clientState.name + " aborted.");
                close(key);
            }
            return;
        }

        int n = clientChannel.read(clientState.readBuffer);
        if(n == -1) {
            close(key);
            System.out.println("Connection " + clientChannel.getRemoteAddress() + "closed");
        }

        /// Ищем нулевой байт в сообщении клиента
        ByteBuffer b = clientState.readBuffer;
        int pos_b = b.position();
        int nullBytePosition = -1;
        for(int i = 0; i < pos_b; i++) {
            if(b.get(i) == 0) {
                nullBytePosition = i;
            }
        }

        /// Если буфер уже переполнен, то закрываем соединение
        if(nullBytePosition == -1) {
            if(!b.hasRemaining()) {
                close(key);
                System.out.println("Connection " + clientChannel.getRemoteAddress() + "closed because of too long name");
            }
            return;
        }

        /// записываем имя в состояние клиента
        clientState.name = new String(b.array(), 0, nullBytePosition, StandardCharsets.US_ASCII);
        log("Got name " + clientState.name + ", sending to generation");

        /// Отправляем клиента на ожидание генерации ключа
        clientState.phase = ClientState.Phase.WAITING;
        submitGeneration(key, clientState.name);

    }


    static void handleWrite(SelectionKey key) throws IOException {
        SocketChannel clientChannel = (SocketChannel)key.channel();
        ClientState clientState = (ClientState)key.attachment();

        int n = clientChannel.write(clientState.writeBuffer);
        System.out.println("Written to: " + clientState.name + n + "  bytes. Remaining: " + clientState.writeBuffer.remaining());

        if(!clientState.writeBuffer.hasRemaining()) {
            close(key);
            System.out.println("Answer to " + clientState.name + " send. Connetion closed");
        }

    }


    static void close(SelectionKey key) {
        key.cancel();
        try {
            key.channel().close();
        } catch (IOException ignored) {
        }
    }


    static byte[] generate(String name) throws InterruptedException {
        log("Начинаю генерацию для " + name);
        Thread.sleep(5000);
        log("Закончил генерацию для " + name);
        return ("Keys for " + name + "\n").getBytes(StandardCharsets.US_ASCII);
    }


    static void submitGeneration(SelectionKey key, String name) {
        generators.submit(() -> {
            try {
                byte[] data = generate(name);
                ready.add(new Result(key, data));
                selector.wakeup();
            } catch (Exception e) {
                log("Ошибка генерации для " + name + ": " + e);
            }
        });
    }


    static void processReady() {
        Result r;
        while ((r = ready.poll()) != null) {
            SelectionKey key = r.key();
            if (!key.isValid()) {
                log("Результат готов, но клиент уже ушёл");
                continue;
            }
            ClientState st = (ClientState) key.attachment();
            st.writeBuffer = ByteBuffer.wrap(r.data());
            st.phase = ClientState.Phase.WRITING;
            key.interestOps(SelectionKey.OP_WRITE);
            log("Ключи для " + st.name + " готовы, начинаю отправку");
        }
    }


    static void log(String msg) {
        System.out.printf("%tT [%s] %s%n", System.currentTimeMillis(), Thread.currentThread().getName(), msg);
    }
}