package com.group7.chat;

import java.io.*;
import java.net.Socket;

/**
 * Represents a connection to a peer node.
 */
public class PeerConnection {
    /*
    FEEDBACK: SECURITY RISK: Non-compliant transport protocol
    - The class uses raw TcP sockets
    - SOCP requires WebSockers and one JSON object per message frame
    - Using plain TCP like this breaks protocol
    - Fix: Migrate to WebSockets and JSON message frames
     */
    private final Socket socket;
    private final BufferedReader reader;
    private final PrintWriter writer;
    private String address;
    private final boolean inbound; // true = inbound connection, false = outbound connection
    private long lastActivity; // Last activity timestamp
    private String remoteNodeId; // Remote node's ID
    
    public PeerConnection(Socket socket, String address, boolean inbound) throws IOException {
        this.socket = socket;
        this.address = address;
        this.inbound = inbound;
        this.reader = new BufferedReader(new InputStreamReader(socket.getInputStream()));
        this.writer = new PrintWriter(socket.getOutputStream(), true);
        this.lastActivity = System.currentTimeMillis();
    }
    
    /**
     * Send a message to the peer.
     */
    public void sendMessage(String message) {
        writer.println(message);
    }
    
    /**
     * Read a message from the peer.
     */
    public String readMessage() throws IOException {
        return reader.readLine();
    }
    
    /**
     * Close the connection.
     */
    public void close() {
        try {
            if (reader != null) reader.close();
            if (writer != null) writer.close();
            if (socket != null && !socket.isClosed()) socket.close();
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
    
    /**
     * Get the connection address.
     */
    public String getAddress() {
        return address;
    }
    
    /**
     * Set the connection address.
     */
    public void setAddress(String address) {
        this.address = address;
    }
    
    /**
     * Check whether this is an inbound connection.
     */
    public boolean isInbound() {
        return inbound;
    }
    
    /**
     * Get the underlying Socket.
     */
    public Socket getSocket() {
        return socket;
    }
    
    /**
     * Check whether the connection is still active.
     */
    public boolean isConnected() {
        return socket != null && socket.isConnected() && !socket.isClosed();
    }
    
    /**
     * Update the last activity timestamp.
     */
    public void updateLastActivity() {
        this.lastActivity = System.currentTimeMillis();
    }
    
    /**
     * Get the last activity timestamp.
     */
    public long getLastActivity() {
        return lastActivity;
    }
    
    /**
     * Check whether the connection has timed out.
     */
    public boolean isTimeout(long timeoutMs) {
        return System.currentTimeMillis() - lastActivity > timeoutMs;
    }
    
    /**
     * Get the remote address.
     */
    public String getRemoteAddress() {
        String remoteAddr = socket.getRemoteSocketAddress().toString();
        // Remove leading slash, e.g., "/127.0.0.1:8080" -> "127.0.0.1:8080"
        if (remoteAddr.startsWith("/")) {
            remoteAddr = remoteAddr.substring(1);
        }
        return remoteAddr;
    }
    
    /**
     * Set the remote node ID.
     */
    public void setRemoteNodeId(String nodeId) {
        this.remoteNodeId = nodeId;
    }
    
    /**
     * Get the remote node ID.
     */
    public String getRemoteNodeId() {
        return remoteNodeId;
    }
}
