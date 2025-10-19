package com.group7.chat;

import com.group7.chat.security.SecurityManager;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Node class in the P2P chat network (updated to support Kademlia-style routing).
 */
public class Node {
    // --- Kademlia constants ---
    public static final int K_VALUE = 20;      // Size of each k-bucket
    private static final int ID_LENGTH = 256;  // Bit length of node ID (SHA-256)

    // --- Core node properties ---
    private final int port;
    private final BigInteger nodeId;
    private ServerSocket serverSocket;
    /*
    FEEDBACK: SECURITY RISK: Uses raw TCP ServerSocket instead of WebSocket
    - The node listens with ServerSocket and connects with Socket (see PeerConnection).
    - SOCP requires WebSocket transport, not plain TCP.
    - Without WebSockets, messages rely on newline splitting, which is unsafe and non-compliant.
    - Also no TLS encryption here, meaning network data isn't protected in transit.
    - Fix: replace ServerSocket/Socket with a WebSocket server & client implementation that sends one JSON per frame.
    */
    private boolean running = false;

    // --- Kademlia routing table ---
    private final List<Map<BigInteger, NodeInfo>> routingTable;

    // --- Connections and state management ---
    private final Map<String, PeerConnection> connections = new ConcurrentHashMap<>();
    private final List<String> bootstrapPeers = new CopyOnWriteArrayList<>(); // Bootstrap peers
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    // --- Service components ---
    private MessageRouter messageRouter;
    private FileTransferService fileTransferService;
    private SecurityManager securityManager;

    private final Map<String, File> pendingFiles = new ConcurrentHashMap<>();

    public static class NodeInfo {
        private final BigInteger nodeId;
        private final String host;
        private final int port;
        private long lastSeen;

        public NodeInfo(BigInteger nodeId, String host, int port) {
            this.nodeId = nodeId;
            this.host = host;
            this.port = port;
            this.lastSeen = System.currentTimeMillis();
        }

        public void updateLastSeen() {
            this.lastSeen = System.currentTimeMillis();
        }

        public BigInteger getNodeId() { return nodeId; }
        public String getHost() { return host; }
        public int getPort() { return port; }
        public String getAddress() { return host + ":" + port; }
        public long getLastSeen() { return lastSeen; }
    }

    public Node(int port) {
        this.port = port;
        this.nodeId = generateNodeId();
        this.messageRouter = new MessageRouter(this);
        this.fileTransferService = new FileTransferService(this);

        this.routingTable = new ArrayList<>(ID_LENGTH);
        for (int i = 0; i < ID_LENGTH; i++) {
            routingTable.add(new ConcurrentHashMap<>());
        }

        try {
            this.securityManager = new SecurityManager(nodeId.toString(16), port);
        } catch (Exception e) {
            System.err.println("Failed to initialize SecurityManager: " + e.getMessage());
            this.securityManager = null;
        }

        System.out.println("Node created, ID: " + nodeId.toString(16).substring(0, 12) + "..., port: " + port);
    }

    private BigInteger generateNodeId() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String randomData = System.currentTimeMillis() + "-" + UUID.randomUUID().toString();
            byte[] hash = md.digest(randomData.getBytes());
            return new BigInteger(1, hash);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Unable to generate node ID", e);
        }
    }

    private BigInteger getDistance(BigInteger id1, BigInteger id2) {
        return id1.xor(id2);
    }

    private int getBucketIndex(BigInteger targetNodeId) {
        BigInteger distance = getDistance(this.nodeId, targetNodeId);
        if (distance.equals(BigInteger.ZERO)) return 0;
        return ID_LENGTH - distance.bitLength();
    }

    public void start() {
        try {
            serverSocket = new ServerSocket(port);
            running = true;
            System.out.println("Node " + getNodeIdString().substring(0, 8) + " started, listening on port: " + port);

            new Thread(this::acceptConnections).start();
            startMaintenanceTasks();
            fileTransferService.start();

            if (securityManager != null) {
                securityManager.start();
            }

            bootstrap();

        } catch (Exception e) {
            System.err.println("Unable to start node: " + e.getMessage());
        }
    }

    public void stop() {
        running = false;
        scheduler.shutdownNow();
        try {
            if (serverSocket != null && !serverSocket.isClosed()) serverSocket.close();
            if (fileTransferService != null) fileTransferService.stop();
            if (securityManager != null) securityManager.stop();
            for (PeerConnection connection : connections.values()) {
                connection.close();
            }
            connections.clear();
            System.out.println("Node " + getNodeIdString().substring(0, 8) + " stopped");
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public void addBootstrapPeer(String address) {
        if (!bootstrapPeers.contains(address)) {
            bootstrapPeers.add(address);
        }
    }

    private void bootstrap() {
        scheduler.schedule(() -> {
            System.out.println("Starting bootstrap process...");
            for (String peerAddress : bootstrapPeers) {
                connectToPeer(peerAddress);
            }
            // Issue a FIND_NODE for our own ID to populate nearby k-buckets
            lookupNodes(this.nodeId);
        }, 1, TimeUnit.SECONDS);
    }

    public boolean connectToPeer(String address) {
        if (connections.containsKey(address)) return true;
        try {
            String[] parts = address.split(":");
            String host = parts[0];
            int peerPort = Integer.parseInt(parts[1]);

            if (host.equals("localhost") && peerPort == this.port) return false;

            Socket socket = new Socket(host, peerPort);
            PeerConnection connection = new PeerConnection(socket, address, false);
            connections.put(address, connection);

            new Thread(() -> handlePeerConnection(connection)).start();
            System.out.println("Connected to node: " + address);

            Message helloMessage = new Message(Message.Type.HELLO, getNodeIdString(), getAddress());
            connection.sendMessage(helloMessage.serialize());

            return true;
        } catch (Exception e) {
            System.err.println("Failed to connect to node " + address + ": " + e.getMessage());
            connections.remove(address);
            return false;
        }
    }

    private void acceptConnections() {
        while (running) {
            try {
                Socket clientSocket = serverSocket.accept();
                String remoteAddress = clientSocket.getInetAddress().getHostAddress() + ":" + clientSocket.getPort();
                PeerConnection connection = new PeerConnection(clientSocket, remoteAddress, true);
                connections.put(remoteAddress, connection);
                new Thread(() -> handlePeerConnection(connection)).start();
            } catch (IOException e) {
                if (running) System.err.println("Error while accepting connection: " + e.getMessage());
            }
        }
    }

    private void handlePeerConnection(PeerConnection connection) {
        try {
            String line;
            while ((line = connection.readMessage()) != null) {
                try {
                    Message message = Message.deserialize(line);
                    messageRouter.handleMessage(connection, message);
                } catch (IllegalArgumentException e) {
                    System.err.println("Received invalid message format: " + line);
                }
            }
        } catch (IOException e) {
            // Connection closed
        } finally {
            System.out.println("Disconnected from node " + connection.getAddress());
            connections.remove(connection.getAddress());
            
            // Notify GUI that a member left
            if (connection.getRemoteNodeId() != null && messageRouter.getMessageListener() != null) {
                messageRouter.getMessageListener().onMemberLeft(connection.getRemoteNodeId());
            }
            
            // Note: do not remove from routing table here; rely on PING failure to confirm offline
        }
    }

    public void updateRoutingTable(NodeInfo nodeInfo) {
        if (nodeInfo.getNodeId().equals(this.nodeId)) return;

        int bucketIndex = getBucketIndex(nodeInfo.getNodeId());
        Map<BigInteger, NodeInfo> bucket = routingTable.get(bucketIndex);

        if (bucket.containsKey(nodeInfo.getNodeId())) {
            bucket.get(nodeInfo.getNodeId()).updateLastSeen();
        } else if (bucket.size() < K_VALUE) {
            bucket.put(nodeInfo.getNodeId(), nodeInfo);
        } else {
            // Bucket is full, try to PING the oldest entry
            NodeInfo oldestNode = bucket.values().stream().min(Comparator.comparingLong(NodeInfo::getLastSeen)).orElse(null);
            if (oldestNode != null) {
                sendPing(oldestNode, (isAlive) -> {
                    if (!isAlive) {
                        bucket.remove(oldestNode.getNodeId());
                        bucket.put(nodeInfo.getNodeId(), nodeInfo);
                    }
                });
            }
        }
    }

    public void lookupNodes(BigInteger targetId) {
        System.out.println("Looking up nodes for target " + targetId.toString(16).substring(0, 8) + "...");
        List<NodeInfo> closest = findClosestNodes(targetId, K_VALUE);
        for (NodeInfo info : closest) {
            PeerConnection conn = getOrCreateConnection(info);
            if (conn != null) {
                Message findNodeMsg = new Message(Message.Type.FIND_NODE, getNodeIdString(), "", info.getNodeId().toString(16));
                conn.sendMessage(findNodeMsg.serialize());
            }
        }
    }

    private void startMaintenanceTasks() {
        // Periodically PING nodes in the routing table to check their health
        scheduler.scheduleAtFixedRate(() -> {
            System.out.println("Running routing table maintenance...");
            for (Map<BigInteger, NodeInfo> bucket : routingTable) {
                for (NodeInfo info : bucket.values()) {
                    sendPing(info, (isAlive) -> {
                        if (!isAlive) {
                            bucket.remove(info.getNodeId());
                            System.out.println("Node " + info.getNodeId().toString(16).substring(0, 8) + " unresponsive, removed from routing table");
                        }
                    });
                }
            }
        }, 1, 5, TimeUnit.MINUTES); // Every 5 minutes

        // Periodically refresh k-buckets, especially those not updated for a long time
        scheduler.scheduleAtFixedRate(() -> {
            System.out.println("Running k-bucket refresh...");
            for (int i = 0; i < ID_LENGTH; i++) {
                // Generate a random ID in each bucket and perform lookup
                BigInteger randomIdInBucket = generateRandomIdInBucket(i);
                lookupNodes(randomIdInBucket);
            }
        }, 10, 15, TimeUnit.MINUTES); // Every 15 minutes
    }

    private void sendPing(NodeInfo target, java.util.function.Consumer<Boolean> callback) {
        PeerConnection conn = getOrCreateConnection(target);
        if (conn != null) {
            Message pingMsg = new Message(Message.Type.PING, getNodeIdString(), "ping", target.getNodeId().toString(16));
            conn.sendMessage(pingMsg.serialize());
            // Simple implementation: assume offline if no PONG within timeout.
            // A more robust implementation would need a callback/correlation manager.
            scheduler.schedule(() -> callback.accept(false), 5, TimeUnit.SECONDS); // 5-second timeout
        } else {
            callback.accept(false);
        }
    }

    private PeerConnection getOrCreateConnection(NodeInfo info) {
        if (connections.containsKey(info.getAddress())) {
            return connections.get(info.getAddress());
        } else {
            if (connectToPeer(info.getAddress())) {
                return connections.get(info.getAddress());
            }
        }
        return null;
    }

    private BigInteger generateRandomIdInBucket(int bucketIndex) {
        BigInteger base = BigInteger.ONE.shiftLeft(ID_LENGTH - 1 - bucketIndex);
        BigInteger randomComponent = new BigInteger(ID_LENGTH - 1 - bucketIndex, new Random());
        return this.nodeId.xor(base.or(randomComponent));
    }

    // --- Original features (adapted) ---
    public void sendChatMessage(String message) {
        Message chatMessage = new Message(Message.Type.CHAT, getNodeIdString(), message);
        messageRouter.broadcastMessage(chatMessage);
    }

    public void sendPrivateMessage(String targetNodeId, String message) {
        System.out.println("Send private message: " + getDisplayName() + " -> " + targetNodeId.substring(0, 8) + "...: " + message);
        Message privateMessage = new Message(Message.Type.PRIVATE_CHAT, getNodeIdString(), message, targetNodeId);
        messageRouter.handleMessage(null, privateMessage);
    }

    public void sendFileRequest(String targetNodeId, File file) {
        pendingFiles.put(file.getName(), file);
        String fileInfo = file.getName() + ":" + file.length();
        Message fileRequest = new Message(Message.Type.FILE_REQUEST, getNodeIdString(), fileInfo, targetNodeId);
        messageRouter.broadcastMessage(fileRequest);
    }

    // --- Getters and Setters ---
    public String getNodeIdString() {
        return nodeId.toString(16);
    }

    /**
     * Get a user-friendly display name.
     */
    public String getDisplayName() {
        return "Node_" + port;
    }

    /**
     * Get a short node ID (for logs).
     */
    public String getShortNodeId() {
        return nodeId.toString(16).substring(0, 8);
    }

    public BigInteger getNodeId() { return nodeId; }
    public String getAddress() { return "localhost:" + port; }
    public Map<String, PeerConnection> getConnections() { return connections; }
    public void setMessageListener(MessageListener listener) { messageRouter.setMessageListener(listener); }

    public List<NodeInfo> findClosestNodes(BigInteger targetId, int count) {
        List<NodeInfo> allNodes = new ArrayList<>();
        for (Map<BigInteger, NodeInfo> bucket : routingTable) {
            allNodes.addAll(bucket.values());
        }
        allNodes.sort(Comparator.comparing(node -> getDistance(node.getNodeId(), targetId)));
        return allNodes.subList(0, Math.min(allNodes.size(), count));
    }

    public int getPort() { return port; }
    public MessageRouter getMessageRouter() { return messageRouter; }
    public FileTransferService getFileTransferService() { return fileTransferService; }
    public File getPendingFile(String fileName) { return pendingFiles.get(fileName); }
    public void removePendingFile(String fileName) { pendingFiles.remove(fileName); }
    public SecurityManager getSecurityManager() { return securityManager; }
    public boolean isSecurityEnabled() { return securityManager != null && securityManager.isSecurityEnabled(); }
    
    // Compatibility methods - keep compatibility with older code
    public void addKnownPeer(String peerAddress) {
        bootstrapPeers.add(peerAddress);
        connectToPeer(peerAddress);
    }
    
    public int getConnectionCount() {
        return connections.size();
    }
    
    public void sendGroupFileRequest(File file) {
        if (fileTransferService != null) {
            fileTransferService.sendFileToAll(file);
        }
    }
    
    public void acceptFileTransfer(String senderId, String fileName, String savePath) {
        if (fileTransferService != null) {
            fileTransferService.acceptFileTransfer(senderId, fileName, savePath);
        }
    }
    
    public void rejectFileTransfer(String senderId, String fileName) {
        if (fileTransferService != null) {
            fileTransferService.rejectFileTransfer(senderId, fileName);
        }
    }
    
    public List<String> getNodeAddresses() {
        List<String> addresses = new ArrayList<>();
        for (PeerConnection conn : connections.values()) {
            addresses.add(conn.getRemoteAddress());
        }
        return addresses;
    }
}
