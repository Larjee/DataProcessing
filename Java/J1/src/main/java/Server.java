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

import org.bouncycastle.cert.X509v3CertificateBuilder;

public class Server {
    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;

        Selector selector = Selector.open();

        ///Конфигурируем сервер
        ServerSocketChannel server= ServerSocketChannel.open();
        server.bind(new InetSocketAddress(port));
        server.configureBlocking(false);
        server.register(selector, SelectionKey.OP_ACCEPT, new ClientState());

        while (true) {
            selector.select();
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
        System.out.println("Accepted name: \"" + clientState.name + "\" from " + clientChannel.getRemoteAddress());

        /// Записываем клиенту какой-то ответ в его выходной буфер
        //String answer = "Got your name: " + clientState.name;

        int longAnswer_size = 5*1024*1024;
        byte[] longAnswer = new byte[longAnswer_size];
        Arrays.fill(longAnswer, (byte)'b');
        longAnswer[longAnswer_size - 1] = '\n';
        clientState.writeBuffer = ByteBuffer.wrap(longAnswer);
        //clientState.writeBuffer = ByteBuffer.wrap(answer.getBytes(StandardCharsets.US_ASCII));
        key.interestOps(SelectionKey.OP_WRITE);//Помечаем что теперь нас интересует возможность писать в буфер
    }


    static void handleWrite(SelectionKey key) throws IOException {
        SocketChannel clientChannel = (SocketChannel)key.channel();
        ClientState clientState = (ClientState)key.attachment();

        int n = clientChannel.write(clientState.writeBuffer);
        System.out.println("Written to: " + clientState.name + n + " bytes. Remaining: " + clientState.writeBuffer.remaining());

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
}