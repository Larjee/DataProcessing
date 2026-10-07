import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.net.Socket;
import java.net.UnknownHostException;


import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public class Client {
    public static void main(String[] args) throws IOException {
        if  (args.length != 3) {
            System.out.println("Usage: java Client <address> <port> <name>");
            System.exit(1);
        }
        String address =  args[0];
        int port = Integer.parseInt(args[1]);
        String name = args[2];

        try(Socket server = new Socket(address, port)){
            OutputStream out = server.getOutputStream();

            out.write(name.getBytes(StandardCharsets.UTF_8));
            out.write(0);
            out.flush();

            byte[] response = server.getInputStream().readAllBytes();
            System.out.println(new String(response, 0, response.length, StandardCharsets.US_ASCII));
        }
    }

}