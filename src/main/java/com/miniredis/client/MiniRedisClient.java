package com.miniredis.client;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Scanner;

public class MiniRedisClient {

    public static void main(String[] args) {
        try (
            Socket socket = new Socket("localhost", 6379);
            InputStream input = socket.getInputStream();
            OutputStream output = new BufferedOutputStream(socket.getOutputStream());
            Scanner scanner = new Scanner(System.in)
        ) {
            System.out.println("Connected to MiniRedis Server!");
            System.out.println("Server: " + readLine(input));

            while (true) {
                System.out.print("MiniRedis> ");
                String command;
                try {
                    command = scanner.nextLine().trim();
                } catch (java.util.NoSuchElementException e) {
                    System.out.println("\nClient closed");
                    break;
                }

                if (command.equalsIgnoreCase("QUIT")) break;
                if (command.isEmpty()) continue;

                // Client-side syntax: GETSTREAM key > output-file
                if (command.toUpperCase().startsWith("GETSTREAM ")) {
                    String[] request = command.split("\\s+>\\s+", 2);
                    if (request.length != 2 || !request[0].matches("(?i)GETSTREAM\\s+\\S+")) {
                        System.out.println("Usage: GETSTREAM key > output-file");
                        continue;
                    }

                    String key = request[0].substring("GETSTREAM".length()).trim();
                    writeLine(output, "GETSTREAM " + key);
                    String marker = readLine(input);
                    if (!"+STREAM".equals(marker)) {
                        System.out.println("Server: " + marker);
                        continue;
                    }

                    DataInputStream dataInput = new DataInputStream(input);
                    long length = dataInput.readLong();
                    if (length < 0) {
                        System.out.println("(nil) - key not found");
                        continue;
                    }

                    Path destination = Path.of(request[1].trim().replaceAll("^['\"]|['\"]$", ""));
                    Path parent = destination.toAbsolutePath().getParent();
                    if (parent != null) Files.createDirectories(parent);

                    byte[] buffer = new byte[64 * 1024];
                    long remaining = length;
                    try (OutputStream fileOutput = new BufferedOutputStream(Files.newOutputStream(destination))) {
                        while (remaining > 0) {
                            int count = (int) Math.min(buffer.length, remaining);
                            dataInput.readFully(buffer, 0, count);
                            fileOutput.write(buffer, 0, count);
                            remaining -= count;
                        }
                    }
                    System.out.println("Saved " + length + " bytes to " + destination);
                    continue;
                }

                writeLine(output, command);
                System.out.println("Server: " + readLine(input));
            }
        } catch (IOException e) {
            System.out.println("Client Error: " + e.getMessage());
        }
    }

    private static void writeLine(OutputStream output, String line) throws IOException {
        output.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        output.flush();
    }

    private static String readLine(InputStream input) throws IOException {
        StringBuilder line = new StringBuilder();
        int value;
        while ((value = input.read()) != -1) {
            if (value == '\n') break;
            if (value != '\r') line.append((char) value);
        }
        if (value == -1 && line.isEmpty()) return null;
        return line.toString();
    }
}
