import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class Client {
    public static void main(String[] args) throws Exception {
        int delay = 0;
        boolean abort = false;
        List<String> options = new ArrayList<>();

        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--abort")) {
                abort = true;
            }
            else if (args[i].equals("--delay") && i + 1 < args.length) {
                delay = Integer.parseInt(args[++i]);
            }
            else {
                options.add(args[i]);
            }
        }

        if (options.size() != 3) {
            System.out.println("Usage: java Client <address> <port> <name>\nOptions: [--delay seconds], [--abort]");
            System.exit(1);
        }

        /// Параметры вызова
        String address = options.get(0);
        int port = Integer.parseInt(options.get(1));
        String name = options.get(2);

        try (Socket server = new Socket(address, port)) {
            OutputStream out = server.getOutputStream();

            out.write(name.getBytes(StandardCharsets.US_ASCII));
            out.write(0);
            out.flush();

            if (abort) {
                System.out.println("Aborting");
                return;
            }
            if (delay > 0) {
                System.out.println("Sleeping " + delay + " seconds...");
                Thread.sleep(delay * 1000L);
            }

            byte[] response = server.getInputStream().readAllBytes();

            /// Приватный ключ в PEM, за ним сертификат в PEM
            String text = new String(response, StandardCharsets.US_ASCII);
            String marker = "-----BEGIN CERTIFICATE-----";
            int pos = text.indexOf(marker);
            if (pos == -1) {
                System.err.println("Bad response from server (" + response.length + " bytes)");
                System.exit(1);
            }
            Files.writeString(Path.of(name + ".key"), text.substring(0, pos));
            Files.writeString(Path.of(name + ".crt"), text.substring(pos));
            System.out.println("Saved: " + name + ".key, " + name + ".crt");
        }
    }
}