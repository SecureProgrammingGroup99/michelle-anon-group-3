package com.group7.chat;

import com.group7.chat.Node.NodeInfo;
import java.io.File;
import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Message router, responsible for routing DOP protocol messages and application-layer messages.
 */
public class MessageRouter {
    private final Node node;
    private final Set<String> processedMessages = new CopyOnWriteArraySet<>();
    private final Map<String, Long> messageTimestamps = new ConcurrentHashMap<>();
    private MessageListener messageListener;

    private static final long CLEANUP_INTERVAL = 300000; // 5 minutes
    private static final long MESSAGE_EXPIRE_TIME = 600000; // 10 minutes

    public MessageRouter(Node node) {
        this.node = node;
        startCleanupTask();
    }

    public void setMessageListener(MessageListener listener) {
        this.messageListener = listener;
    }
    
    public MessageListener getMessageListener() {
        return messageListener;
    }

    /**
     * Handle all received messages.
     */
    public void handleMessage(PeerConnection source, Message message) {
        if (isMessageProcessed(message)) {
            return; // Ignore duplicate messages
        }
        markMessageAsProcessed(message);

        // Update routing info for the sender node
        updateSenderNodeInfo(message);

        switch (message.getType()) {
            // --- DOP protocol messages ---
            case PING:
                handlePingMessage(source, message);
                break;
            case PONG:
                handlePongMessage(source, message);
                break;
            case FIND_NODE:
                handleFindNodeMessage(source, message);
                break;
            case NEIGHBORS:
                handleNeighborsMessage(source, message);
                break;

            // --- Application-layer messages ---
            case HELLO:
                handleHelloMessage(source, message);
                break;
            case CHAT:
                handleChatMessage(source, message);
                break;
            case PRIVATE_CHAT:
                handlePrivateChatMessage(source, message);
                break;
            case FILE_REQUEST:
                // File requests also need routing
                routeAppMessage(source, message);
                break;
            case FILE_TRANSFER:
                // File transfer responses also need routing
                routeAppMessage(source, message);
                break;

            default:
                // For other application-layer messages, route uniformly
                routeAppMessage(source, message);
        }
    }

    /**
     * Route application-layer messages (e.g., CHAT, PRIVATE_CHAT).
     */
    private void routeAppMessage(PeerConnection source, Message message) {
        System.out.println("Routing application message: " + message.getType() + ", target: " + 
            (message.getTargetId() != null ? message.getTargetId().substring(0, 8) + "..." : "null") + 
            ", my ID: " + node.getNodeIdString().substring(0, 8) + "...");
        
        // Check if the message is addressed to self
        if (message.getTargetId() != null && message.getTargetId().equals(node.getNodeIdString())) {
            System.out.println("Message is for me, processing locally");
            // Process locally
            processLocalAppMessage(message);
        } else {
            System.out.println("Message is not for me, check if it can be forwarded: " + message.canForward());
            // Not for me, or needs broadcast → forward
            if (message.canForward()) {
                System.out.println("Start forwarding message");
                forwardMessage(source, message);
            } else {
                System.out.println("Message cannot be forwarded (TTL=" + message.getTtl() + ")");
            }
        }
    }

    /**
     * Process application-layer messages locally.
     */
    private void processLocalAppMessage(Message message) {
        if (messageListener == null) return;

        switch (message.getType()) {
            case PRIVATE_CHAT:
                System.out.println("Process local private message: " + message.getSenderId().substring(0, 8) + "... -> " + node.getDisplayName() + ": " + message.getContent());
                messageListener.onPrivateChatMessageReceived(message.getSenderId(), message.getContent());
                break;
            case FILE_REQUEST:
                handleFileTransferRequest(null, message);
                break;
            case FILE_TRANSFER:
                handleFileTransferResponse(null, message);
                break;
            // Other types that need local handling can be added here
        }
    }

    /**
     * Broadcast a message to the network (used for self-initiated group chat, etc.).
     */
    public void broadcastMessage(Message message) {
        markMessageAsProcessed(message);
        forwardMessage(null, message);
    }

    /**
     * Forward messages (simplified version for small networks).
     */
    private void forwardMessage(PeerConnection source, Message message) {
        Message forwardMessage = message.createForwardCopy();
        String serialized = forwardMessage.serialize();

        // If broadcast or group chat, send to all neighbors
        if (message.getTargetId() == null) {
            for (PeerConnection connection : node.getConnections().values()) {
                if (connection != source && connection.isConnected()) {
                    connection.sendMessage(serialized);
                }
            }
        } else {
            // For private messages, try sending directly to the target node first
            String targetNodeId = message.getTargetId();
            boolean sentDirectly = false;
            
            System.out.println("Forward private message, target: " + targetNodeId.substring(0, 8) + "..., current connection count: " + node.getConnections().size());
            
            // Check if there is a direct connection to the target node
            for (PeerConnection connection : node.getConnections().values()) {
                String remoteId = connection.getRemoteNodeId();
                System.out.println("Check connection: " + connection.getAddress() + ", remote ID: " + (remoteId != null ? remoteId.substring(0, 8) + "..." : "null"));
                
                if (connection != source && connection.isConnected() && 
                    targetNodeId.equals(connection.getRemoteNodeId())) {
                    System.out.println("Found direct connection, sending private message to: " + connection.getAddress());
                    connection.sendMessage(serialized);
                    sentDirectly = true;
                    break;
                }
            }
            
            // If no direct connection, flood to all neighbors
            if (!sentDirectly) {
                System.out.println("No direct connection to target, flooding private message");
                for (PeerConnection connection : node.getConnections().values()) {
                    if (connection != source && connection.isConnected()) {
                        connection.sendMessage(serialized);
                    }
                }
            }
        }
    }

    // --- DOP message handlers ---

    private void handlePingMessage(PeerConnection source, Message message) {
        // Reply with PONG
        Message pongMessage = new Message(Message.Type.PONG, node.getNodeIdString(), "pong");
        source.sendMessage(pongMessage.serialize());
    }

    private void handlePongMessage(PeerConnection source, Message message) {
        // PONG confirms the peer is online; its info has been updated at the start of handleMessage via updateSenderNodeInfo
        System.out.println("Received PONG from " + message.getSenderId().substring(0, 8));
    }

    private void handleFindNodeMessage(PeerConnection source, Message message) {
        String targetIdStr = message.getTargetId();
        if (targetIdStr == null) return;

        System.out.println("Received FIND_NODE from " + message.getSenderId().substring(0, 8));

        BigInteger targetId = new BigInteger(targetIdStr, 16);
        List<NodeInfo> closestNodes = node.findClosestNodes(targetId, Node.K_VALUE);

        // Serialize node info as content
        StringBuilder contentBuilder = new StringBuilder();
        for (NodeInfo info : closestNodes) {
            contentBuilder.append(info.getNodeId().toString(16)).append(",")
                          .append(info.getHost()).append(",")
                          .append(info.getPort()).append(";");
        }

        Message neighborsMessage = new Message(Message.Type.NEIGHBORS, node.getNodeIdString(), contentBuilder.toString());
        source.sendMessage(neighborsMessage.serialize());
    }

    private void handleNeighborsMessage(PeerConnection source, Message message) {
        System.out.println("Received NEIGHBORS list from " + message.getSenderId().substring(0, 8));
        String content = message.getContent();
        if (content.isEmpty()) return;

        String[] nodesStr = content.split(";");
        for (String nodeStr : nodesStr) {
            String[] parts = nodeStr.split(",");
            if (parts.length == 3) {
                try {
                    BigInteger nodeId = new BigInteger(parts[0], 16);
                    String host = parts[1];
                    int port = Integer.parseInt(parts[2]);

                    NodeInfo newNode = new NodeInfo(nodeId, host, port);
                    node.updateRoutingTable(newNode);

                    // Try connecting to newly discovered node to enrich connections
                    if (!node.getConnections().containsKey(newNode.getAddress())) {
                        node.connectToPeer(newNode.getAddress());
                    }
                } catch (NumberFormatException e) {
                    System.err.println("Failed to parse NEIGHBORS message: " + nodeStr);
                }
            }
        }
    }

    // --- Application-layer handlers (partial) ---

    private void handleHelloMessage(PeerConnection source, Message message) {
        // HELLO is used primarily for initial connection and information exchange in DOP
        // Node info has already been updated at the start of handleMessage
        System.out.println("Received HELLO from " + message.getSenderId().substring(0, 8));

        // Set remote node ID on this connection
        source.setRemoteNodeId(message.getSenderId());

        // Notify GUI that a new member joined
        if (messageListener != null) {
            messageListener.onMemberJoined(message.getSenderId(), message.getContent());
        }

        // Reply with HELLO to confirm connection
        if (source.isInbound()) {
            Message replyHello = new Message(Message.Type.HELLO, node.getNodeIdString(), node.getAddress());
            source.sendMessage(replyHello.serialize());
        }

        // Initiate node discovery to get the peer's neighbors
        Message findNodeMessage = new Message(Message.Type.FIND_NODE, node.getNodeIdString(), "", message.getSenderId());
        source.sendMessage(findNodeMessage.serialize());
    }

    private void handleChatMessage(PeerConnection source, Message message) {
        String content = message.getContent();
        
        // Check if it's a file transfer response message
        if (content.startsWith("ACCEPT:") || content.startsWith("REJECT:")) {
            // Delegate to file transfer response handler
            handleFileTransferResponse(source, message);
        } else if (messageListener != null) {
            messageListener.onChatMessageReceived(message.getSenderId(), content);
        }
        
        // Forwarding logic is handled by routeAppMessage and forwardMessage
        if (message.canForward()) {
            forwardMessage(source, message);
        }
    }

    private void handlePrivateChatMessage(PeerConnection source, Message message) {
        System.out.println("Handle private message: " + message.getSenderId().substring(0, 8) + "... -> " + 
            (message.getTargetId() != null ? message.getTargetId().substring(0, 8) + "..." : "null"));
        // Private messages must be routed via the routing system
        routeAppMessage(source, message);
    }

    private void handleFileTransferRequest(PeerConnection source, Message message) {
        if (messageListener == null) return;
        String[] parts = message.getContent().split(":");
        if (parts.length >= 2) {
            try {
                String fileName = parts[0];
                long fileSize = Long.parseLong(parts[1]);
                messageListener.onFileTransferRequest(message.getSenderId(), fileName, fileSize);
            } catch (NumberFormatException e) {
                System.err.println("Failed to parse file size: " + parts[1]);
            }
        }
    }

    private void handleFileTransferResponse(PeerConnection source, Message message) {
        if (messageListener == null) return;
        String content = message.getContent();
        String senderId = message.getSenderId();

        if (content.startsWith("ACCEPT:")) {
            String fileInfo = content.substring(7);
            String[] parts = fileInfo.split(":", 2);
            if (parts.length >= 2) {
                String fileName = parts[0];
                String savePath = parts[1];
                messageListener.onSystemMessage("User " + senderId + " accepted file transfer: " + fileName);
                startFileTransfer(senderId, fileName, savePath);
            }
        } else if (content.startsWith("REJECT:")) {
            String fileName = content.substring(7);
            messageListener.onSystemMessage("User " + senderId + " rejected file transfer: " + fileName);
        }
    }

    // --- Helpers ---

    private void updateSenderNodeInfo(Message message) {
        try {
            BigInteger senderNodeId = new BigInteger(message.getSenderId(), 16);
            // Assume the message content contains address info, or get it from the connection.
            // In our new design, HELLO should contain the address.
            String content = message.getContent();
            if (message.getType() == Message.Type.HELLO && content.contains(":")) {
                String[] parts = content.split(":");
                String host = parts[0];
                int port = Integer.parseInt(parts[1]);
                NodeInfo senderInfo = new NodeInfo(senderNodeId, host, port);
                node.updateRoutingTable(senderInfo);
            }
        } catch (Exception e) {
            // Suppress noisy logs
            // System.err.println("Failed to update sender node info: " + e.getMessage());
        }
    }

    private boolean isMessageProcessed(Message message) {
        return processedMessages.contains(message.getMessageId());
    }

    private void markMessageAsProcessed(Message message) {
        processedMessages.add(message.getMessageId());
        messageTimestamps.put(message.getMessageId(), System.currentTimeMillis());
    }

    private void startCleanupTask() {
        Timer cleanupTimer = new Timer("MessageRouter-Cleanup", true);
        cleanupTimer.scheduleAtFixedRate(new TimerTask() {
            @Override
            public void run() {
                long currentTime = System.currentTimeMillis();
                messageTimestamps.entrySet().removeIf(entry -> currentTime - entry.getValue() > MESSAGE_EXPIRE_TIME);
                processedMessages.retainAll(messageTimestamps.keySet());
            }
        }, CLEANUP_INTERVAL, CLEANUP_INTERVAL);
    }

    private void startFileTransfer(String targetNodeId, String fileName, String savePath) {
        File fileToSend = node.getPendingFile(fileName);
        if (fileToSend != null && fileToSend.exists()) {
            node.getFileTransferService().sendFile(targetNodeId, fileToSend, savePath);
            node.removePendingFile(fileName);
        } else {
            System.err.println("Cannot find file to send: " + fileName);
        }
    }
    
}
