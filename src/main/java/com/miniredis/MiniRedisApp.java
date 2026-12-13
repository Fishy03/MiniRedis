
package com.miniredis;

import com.miniredis.server.RedisServer;
import com.miniredis.client.MiniRedisGUI;
import javax.swing.SwingUtilities;

public class MiniRedisApp {

    public static void main(String[] args) {

        // Start the Redis server in the background.
        Thread serverThread = new Thread(() -> {
            RedisServer.main(args);
        }, "MiniRedis-Server");

        // Allow the server thread to stop when the GUI application exits.
        serverThread.setDaemon(true);
        serverThread.start();

        // Give the server a moment to start.
        try {
            Thread.sleep(1500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }

        // Open the GUI.
        SwingUtilities.invokeLater(() -> {
            MiniRedisGUI gui = new MiniRedisGUI();
            gui.setVisible(true);
        });
    }
}
