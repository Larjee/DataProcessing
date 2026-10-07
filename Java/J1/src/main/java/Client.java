import java.net.Socket;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.ArrayList;

public class Client {
    public static void main(String[] args) throws Exception {
        int delay = 0;
        boolean abort = false;
        List<String> options = new ArrayList<>();

        for(int i = 0; i < args.length; i++) {
            if (args[i].equals("--abort")) {
                abort = true;
            }
            else if (args[i].equals("--delay") && i+1 < args.length) {
                delay = Integer.parseInt(args[++i]);
            }
            else {
                options.add(args[i]);
            }
        }

        if  (options.size() != 3) {
            System.out.println("Usage: java Client <address> <port> <name>\nOptions: [--delay milliseconds], [--abort]");
            System.exit(1);
        }

        /// Параметры вызова
        String address = options.get(0);
        int port = Integer.parseInt(options.get(1));
        String name = options.get(2);

        try(Socket server = new Socket(address, port)){
            OutputStream out = server.getOutputStream();

            out.write(name.getBytes(StandardCharsets.UTF_8));
            out.write(0);
            out.flush();

            if (abort) {
                System.out.println("Aborting");
                return;
            }
            if (delay > 0) {
                System.out.println("Sleeping " + delay + " milliseconds...");
                Thread.sleep(delay);
            }

            byte[] response = server.getInputStream().readAllBytes();
            //System.out.println(new String(response, 0, response.length, StandardCharsets.US_ASCII));
        }
    }

}