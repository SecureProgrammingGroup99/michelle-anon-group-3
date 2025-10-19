package com.group7.chat;

import java.util.UUID;

/**
 * Network message class, encapsulates messages transmitted in the P2P network.
 */
public class Message {
    public enum Type {
        // --- Original message types ---
        HELLO,              // Handshake message
        CHAT,               // Group chat message
        PRIVATE_CHAT,       // Private chat message
        FILE_TRANSFER,      // File transfer
        FILE_REQUEST,       // File transfer request
        PEER_LIST,          // Peer list sharing (to be replaced by NEIGHBORS)
        KEY_EXCHANGE,       // Key exchange message
        SECURE_CHAT,        // Secure group chat message
        SECURE_PRIVATE_CHAT,// Secure private chat message

        // --- Distributed Overlay Network (DOP) message types ---
        PING,               // Check if node is online
        PONG,               // Response to PING
        FIND_NODE,          // Request to get the list of nodes closest to the target ID
        NEIGHBORS,          // Response to FIND_NODE, contains a node list
        SECURE_MESSAGE      // Secure message type
    }

    private final String messageId;
    private final Type type;
    private final String senderId;
    private final String content;
    private final long timestamp;
    private int ttl; // Time To Live
    private String targetId; // Target ID (used for private chat, FIND_NODE, etc.)

    // Constructors remain unchanged
    public Message(Type type, String senderId, String content) {
        this.messageId = UUID.randomUUID().toString();
        this.type = type;
        this.senderId = senderId;
        this.content = content;
        this.timestamp = System.currentTimeMillis();
        this.ttl = 10; // Default TTL
        this.targetId = null;
    }

    public Message(Type type, String senderId, String content, String targetId) {
        this.messageId = UUID.randomUUID().toString();
        this.type = type;
        this.senderId = senderId;
        this.content = content;
        this.timestamp = System.currentTimeMillis();
        this.ttl = 10;
        this.targetId = targetId;
    }

    public Message(String messageId, Type type, String senderId, String content, long timestamp, int ttl, String targetId) {
        this.messageId = messageId;
        this.type = type;
        this.senderId = senderId;
        this.content = content;
        this.timestamp = timestamp;
        this.ttl = ttl;
        this.targetId = targetId;
    }

    /**
     * Serialization and deserialization (unchanged).
     */
    public String serialize() {
        String encodedContent = encodeContent(content);
        String encodedTargetId = targetId != null ? encodeContent(targetId) : "";
        return String.format("%s|%s|%s|%s|%d|%d|%s",
            messageId, type.name(), senderId, encodedContent, timestamp, ttl, encodedTargetId);
    }

    public static Message deserialize(String data) {
        try {
            String[] parts = data.split("\\|", 7);
            if (parts.length < 6) {
                throw new IllegalArgumentException("Invalid message format: " + data);
            }
            String messageId = parts[0];
            Type type = Type.valueOf(parts[1]);
            String senderId = parts[2];
            String content = decodeContent(parts[3]);
            long timestamp = Long.parseLong(parts[4]);
            int ttl = Integer.parseInt(parts[5]);
            String targetId = parts.length > 6 && !parts[6].isEmpty() ? decodeContent(parts[6]) : null;
            return new Message(messageId, type, senderId, content, timestamp, ttl, targetId);
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to deserialize message: " + data, e);
        }
    }

    // Content encoding/decoding (unchanged)
    private static String encodeContent(String content) {
        if (content == null) return "";
        return content.replace("\\", "\\\\").replace("|", "\\|").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String decodeContent(String encodedContent) {
        if (encodedContent == null || encodedContent.isEmpty()) return "";
        return encodedContent.replace("\\r", "\r").replace("\\n", "\n").replace("\\|", "|").replace("\\\\", "\\");
    }

    // Getters
    public String getMessageId() { return messageId; }
    public Type getType() { return type; }
    public String getSenderId() { return senderId; }
    public String getContent() { return content; }
    public long getTimestamp() { return timestamp; }
    public int getTtl() { return ttl; }
    public String getTargetId() { return targetId; }

    // Helper methods
    public Message createForwardCopy() {
        return new Message(messageId, type, senderId, content, timestamp, ttl - 1, targetId);
    }

    public boolean canForward() {
        return ttl > 0;
    }
    
    public boolean isSecureMessage() {
        return type == Type.SECURE_MESSAGE || type == Type.SECURE_CHAT || type == Type.SECURE_PRIVATE_CHAT;
    }

    @Override
    public String toString() {
        return String.format("Message{id=%s, type=%s, sender=%s, target=%s, content='%s'}",
            messageId.substring(0, 8), type, senderId.substring(0, 8), targetId != null ? targetId.substring(0, 8) : "N/A", content);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || getClass() != obj.getClass()) return false;
        Message message = (Message) obj;
        return messageId.equals(message.messageId);
    }

    @Override
    public int hashCode() {
        return messageId.hashCode();
    }
}
