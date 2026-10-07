import java.nio.ByteBuffer;

public class ClientState {
    /// С него читаем
    ByteBuffer readBuffer = ByteBuffer.allocate(1024);

    /// Имя при подключении
    String name;

    /// Сюда будем писать
    ByteBuffer writeBuffer;
}