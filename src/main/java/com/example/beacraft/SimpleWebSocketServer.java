package com.example.beacraft;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

public class SimpleWebSocketServer extends WebSocketServer {

    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-server");
    private final AtomicInteger activeConnections = new AtomicInteger(0);

    public SimpleWebSocketServer(InetSocketAddress address) {
        super(address);
    }

    @Override
    public void onOpen(WebSocket conn, ClientHandshake handshake) {
        int count = activeConnections.incrementAndGet();
        LOGGER.info("New connection from " + conn.getRemoteSocketAddress());
        LOGGER.info("Active WebSocket connections: " + count);
        // Send a welcome message
        conn.send("{\"status\": \"CONNECTED\", \"message\": \"Welcome to BeaCraft\"}");
    }

    @Override
    public void onClose(WebSocket conn, int code, String reason, boolean remote) {
        int count = activeConnections.updateAndGet(v -> Math.max(0, v - 1));
        LOGGER.info(
                "Closed " + conn.getRemoteSocketAddress() + " with exit code " + code + " additional info: " + reason);
        LOGGER.info("Active WebSocket connections: " + count);
    }

    @Override
    public void onMessage(WebSocket conn, String message) {
        LOGGER.info("Received message from " + conn.getRemoteSocketAddress() + ": " + message);
        // Execute on Main Thread to avoid concurrency issues with Minecraft Logic
        // This is critical for ActionManager state consistency (currentActionName,
        // etc.)
        net.minecraft.client.MinecraftClient.getInstance().execute(() -> {
            ActionManager.handleCommand(message);
        });
    }

    @Override
    public void onError(WebSocket conn, Exception ex) {
        LOGGER.error("An error occurred on connection " + (conn != null ? conn.getRemoteSocketAddress() : "null") + ":"
                + ex);
    }

    @Override
    public void onStart() {
        LOGGER.info("WebSocket Server started successfully");
    }

    public boolean hasActiveConnections() {
        return activeConnections.get() > 0;
    }

    public int getActiveConnectionsCount() {
        return activeConnections.get();
    }
}
