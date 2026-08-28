package com.example.beacraft;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.BindException;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

public class SimpleWebSocketServer extends WebSocketServer {

    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-server");
    private final AtomicInteger activeConnections = new AtomicInteger(0);
    private final String handshakeJson;

    public SimpleWebSocketServer(InetSocketAddress address, String handshakeJson) {
        super(address);
        this.handshakeJson = handshakeJson;
    }

    @Override
    public void onOpen(WebSocket conn, ClientHandshake handshake) {
        int count = activeConnections.incrementAndGet();
        LOGGER.info("New connection from " + conn.getRemoteSocketAddress());
        LOGGER.info("Active WebSocket connections: " + count);
        // who the agent is actually talking to: version, protocol, actions
        conn.send(handshakeJson);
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
        // start() reports a busy port here, asynchronously, not by throwing: this
        // used to scroll past as one line and the mod looked like it had started
        if (conn == null && ex instanceof BindException) {
            LOGGER.error("PORT " + getPort() + " IS ALREADY IN USE. BeaCraft is NOT listening: nothing can "
                    + "drive the game. Free the port or change it in config/beacraft.json.", ex);
            return;
        }
        LOGGER.error("An error occurred on connection " + (conn != null ? conn.getRemoteSocketAddress() : "null") + ":"
                + ex);
    }

    @Override
    public void onStart() {
        LOGGER.info("WebSocket Server started successfully on port " + getPort());
    }

    public boolean hasActiveConnections() {
        return activeConnections.get() > 0;
    }

    public int getActiveConnectionsCount() {
        return activeConnections.get();
    }
}
