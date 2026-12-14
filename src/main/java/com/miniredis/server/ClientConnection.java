package com.miniredis.server;

import com.miniredis.command.CommandHandler;
import com.miniredis.store.Store;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public class ClientConnection extends Thread {

    private static final int STREAM_CHUNK_SIZE = 64 * 1024;

    private final Socket socket;
    private final Store store;

    public ClientConnection(Socket socket, Store store) {
        this.socket = socket;
        this.store = store;
    }

    @Override
    public void run() {
        try (
            Socket clientSocket = socket;
            BufferedReader input = new BufferedReader(
                new InputStreamReader(clientSocket.getInputStream(), StandardCharsets.UTF_8)
            );
            BufferedOutputStream bufferedOutput = new BufferedOutputStream(clientSocket.getOutputStream());
            DataOutputStream binaryOutput = new DataOutputStream(bufferedOutput)
        ) {
            writeLine(bufferedOutput, "+OK MiniRedis connected");
            CommandHandler handler = new CommandHandler(store);
            String command;

            while ((command = input.readLine()) != null) {
                System.out.println("Received: " + command);
                String trimmed = command.trim();

                if (trimmed.regionMatches(true, 0, "GETSTREAM", 0, "GETSTREAM".length())) {
                    String[] parts = trimmed.split("\\s+");
                    if (parts.length != 2 || !parts[0].equalsIgnoreCase("GETSTREAM")) {
                        writeLine(bufferedOutput, "-ERR Usage: GETSTREAM key");
                        continue;
                    }

                    // The marker is a text line. It is followed by an 8-byte
                    // big-endian length (-1 means missing), then exactly that many bytes.
                    writeLine(bufferedOutput, "+STREAM");
                    store.writeValueTo(parts[1], binaryOutput, STREAM_CHUNK_SIZE);
                    continue;
                }

                writeLine(bufferedOutput, handler.execute(command));
            }
        } catch (IOException e) {
            System.out.println("Client disconnected: " + e.getMessage());
        } catch (RuntimeException e) {
            System.out.println("Client request failed: " + e.getMessage());
        }
    }

    private static void writeLine(OutputStream output, String line) throws IOException {
        output.write(line.getBytes(StandardCharsets.UTF_8));
        output.write('\n');
        output.flush();
    }
}
