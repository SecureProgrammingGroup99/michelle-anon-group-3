package com.group7.chat;

import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.math.BigInteger;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * File Transfer Service class, responsible for actual file data transfer.
 */
public class FileTransferService {
    private final Node node;
    private final ExecutorService transferExecutor;
    private final ConcurrentHashMap<String, FileTransferSession> activeSessions;
    private ServerSocket fileTransferServer;
    private final int fileTransferPort;
    private boolean running = false;
    
    public FileTransferService(Node node) {
        this.node = node;
        this.transferExecutor = Executors.newCachedThreadPool();
        this.activeSessions = new ConcurrentHashMap<>();
        this.fileTransferPort = node.getPort() + 1000; // Use main port + 1000 as the file transfer port
    }
    
    /**
     * Start the file transfer service.
     */
    public void start() {
        try {
            fileTransferServer = new ServerSocket(fileTransferPort);
            running = true;
            
            // Start the file transfer server thread
            transferExecutor.submit(this::acceptFileTransferConnections);
            
            System.out.println("File transfer service started, port: " + fileTransferPort);
        } catch (IOException e) {
            System.err.println("Unable to start file transfer service: " + e.getMessage());
        }
    }
    
    /**
     * Stop the file transfer service.
     */
    public void stop() {
        running = false;
        try {
            if (fileTransferServer != null && !fileTransferServer.isClosed()) {
                fileTransferServer.close();
            }
            transferExecutor.shutdown();
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
    
    /**
     * Accept file transfer connections.
     */
    private void acceptFileTransferConnections() {
        while (running) {
            try {
                Socket clientSocket = fileTransferServer.accept();
                transferExecutor.submit(() -> handleFileTransferConnection(clientSocket));
            } catch (IOException e) {
                if (running) {
                    System.err.println("Error while accepting file transfer connection: " + e.getMessage());
                }
            }
        }
    }
    
    /**
     * Handle a file transfer connection.
     */
    private void handleFileTransferConnection(Socket socket) {
        try {
            System.out.println("[File Transfer] Accepted a new file transfer connection");
            
            // Get input stream
            InputStream inputStream = socket.getInputStream();
            
            // Read 4-byte header length
            byte[] lengthBytes = new byte[4];
            int bytesRead = 0;
            while (bytesRead < 4) {
                int read = inputStream.read(lengthBytes, bytesRead, 4 - bytesRead);
                if (read == -1) {
                    throw new IOException("Connection closed unexpectedly");
                }
                bytesRead += read;
            }
            
            // Parse header length
            int headerLength = ((lengthBytes[0] & 0xFF) << 24) |
                              ((lengthBytes[1] & 0xFF) << 16) |
                              ((lengthBytes[2] & 0xFF) << 8) |
                              (lengthBytes[3] & 0xFF);
            
            System.out.println("[File Transfer] Header length: " + headerLength);
            
            // Read header
            byte[] headerBytes = new byte[headerLength];
            bytesRead = 0;
            while (bytesRead < headerLength) {
                int read = inputStream.read(headerBytes, bytesRead, headerLength - bytesRead);
                if (read == -1) {
                    throw new IOException("Connection closed unexpectedly");
                }
                bytesRead += read;
            }
            
            String header = new String(headerBytes, "UTF-8");
            System.out.println("[File Transfer] Received transfer header: " + header);
            
            // Parse with a limited split to avoid mis-splitting colons in the path
            String[] parts = header.split(":", 5);
            if (parts.length >= 5) {
                String action = parts[0];
                String sessionId = parts[1];
                String fileName = parts[2];
                long fileSize = Long.parseLong(parts[3]);
                String savePath = parts[4]; // Full path here, possibly containing colons
                
                System.out.println("[File Transfer] Parsed - Action: " + action + ", Session: " + sessionId + 
                                 ", Filename: " + fileName + ", Size: " + fileSize + ", Path: " + savePath);
                
                if ("SEND".equals(action)) {
                    // Receive file, using the save path from the transfer header
                    receiveFileWithBinaryProtocol(socket, inputStream, sessionId, fileName, fileSize, savePath);
                }
            }
            
        } catch (Exception e) {
            System.err.println("Error while handling file transfer connection: " + e.getMessage());
            e.printStackTrace();
        } finally {
            try {
                socket.close();
            } catch (IOException e) {
                // Ignore close exception
            }
        }
    }
    
    /**
     * Send a file to the specified node.
     */
    public void sendFile(String targetNodeId, File file, String savePath) {
        transferExecutor.submit(() -> {
            try {
                System.out.println("[File Transfer] Start processing file send request");
                System.out.println("[File Transfer] Target Node ID: " + targetNodeId);
                System.out.println("[File Transfer] File: " + file.getName() + " (" + file.length() + " bytes)");
                System.out.println("[File Transfer] Save path: " + savePath);
                
                // Get the target node's connection info
                String targetAddress = null;
                String remoteNodeId = null;
                
                // If broadcast, send to the first connected node
                if ("broadcast".equals(targetNodeId)) {
                    var connections = node.getConnections();
                    System.out.println("[File Transfer] Broadcast mode, current connection count: " + connections.size());
                    if (!connections.isEmpty()) {
                        var firstConnection = connections.values().iterator().next();
                        targetAddress = firstConnection.getRemoteAddress();
                        remoteNodeId = firstConnection.getRemoteNodeId();
                        System.out.println("[File Transfer] Broadcast mode, selected connection: " + targetAddress);
                        System.out.println("[File Transfer] Remote node ID of the connection: " + remoteNodeId);
                    } else {
                        System.out.println("[File Transfer] Broadcast mode failed: no available connections");
                    }
                } else {
                    // Find a specific target node connection
                    for (var connection : node.getConnections().values()) {
                        if (targetNodeId.equals(connection.getRemoteNodeId())) {
                            targetAddress = connection.getRemoteAddress();
                            break;
                        }
                    }
                }
                
                if (targetAddress == null) {
                    System.err.println("Cannot find target node connection: " + targetNodeId);
                    if (node.getMessageRouter().getMessageListener() != null) {
                        node.getMessageRouter().getMessageListener().onSystemMessage(
                            "File send failed: target node not found " + targetNodeId);
                    }
                    return;
                }
                
                // Parse address and port
                String normalizedAddress = targetAddress.replace("localhost", "127.0.0.1");
                
                // Remove all leading slashes, handling formats like "/127.0.0.1:8080" or "localhost/127.0.0.1:9081"
                while (normalizedAddress.startsWith("/")) {
                    normalizedAddress = normalizedAddress.substring(1);
                }
                
                // Handle possible complex formats like "localhost/127.0.0.1:9081"
                if (normalizedAddress.contains("/")) {
                    // Take the part after the last slash
                    normalizedAddress = normalizedAddress.substring(normalizedAddress.lastIndexOf("/") + 1);
                }
                
                String[] addressParts = normalizedAddress.split(":");
                
                if (addressParts.length != 2) {
                    String errorMsg = "Invalid target address format: " + targetAddress + " (normalized: " + normalizedAddress + ")";
                    System.err.println("[File Transfer] " + errorMsg);
                    if (node.getMessageRouter().getMessageListener() != null) {
                        node.getMessageRouter().getMessageListener().onSystemMessage(
                            "File send failed: " + errorMsg);
                    }
                    return;
                }
                
                String host = addressParts[0];
                int basePort;
                
                // Special handling for broadcast mode: try to get the real node info from the routing table
                if ("broadcast".equals(targetNodeId) && remoteNodeId != null) {
                    try {
                        // Find real port via node ID from the routing table
                        BigInteger targetNodeBigId = new BigInteger(remoteNodeId, 16);
                        // Find the closest node (should be the target)
                        List<Node.NodeInfo> closestNodes = node.findClosestNodes(targetNodeBigId, 1);
                        
                        if (!closestNodes.isEmpty()) {
                            Node.NodeInfo nodeInfo = closestNodes.get(0);
                            // Ensure it is the same node
                            if (nodeInfo.getNodeId().equals(targetNodeBigId)) {
                                basePort = nodeInfo.getPort();
                                System.out.println("[File Transfer] Broadcast - got real node port from routing table: " + basePort);
                            } else {
                                // If not the same, use connection port
                                basePort = Integer.parseInt(addressParts[1]);
                                System.out.println("[File Transfer] Broadcast - using connection port: " + basePort);
                            }
                        } else {
                            // Fix: should not use the connection port; should compute file transfer port from the node's base port
                            // For localhost, try to infer base port from connection port
                            int connectionPort = Integer.parseInt(addressParts[1]);
                            if (connectionPort > 1000) {
                                // Assume it is a random ephemeral port; try a default base port fallback
                                basePort = 8080; // Default base port
                                System.out.println("[File Transfer] Broadcast - node not found in routing table, using default base port: " + basePort);
                            } else {
                                basePort = connectionPort;
                                System.out.println("[File Transfer] Broadcast - node not found in routing table, using connection port: " + basePort);
                            }
                        }
                    } catch (Exception e) {
                        // Parsing failed, use default base port
                        basePort = 8080; // Default base port
                        System.out.println("[File Transfer] Broadcast - failed to parse node ID, using default base port: " + basePort);
                    }
                } else {
                    // Non-broadcast mode, try to get real node info from the routing table
                    try {
                        // If we have a target node ID, try to get the real port from the routing table
                        if (targetNodeId != null && !targetNodeId.isEmpty()) {
                            try {
                                BigInteger targetNodeBigId = new BigInteger(targetNodeId, 16);
                                // Find the closest node
                                List<Node.NodeInfo> closestNodes = node.findClosestNodes(targetNodeBigId, 1);
                                
                                if (!closestNodes.isEmpty()) {
                                    Node.NodeInfo nodeInfo = closestNodes.get(0);
                                    // Use the node's real port
                                    basePort = nodeInfo.getPort();
                                    System.out.println("[File Transfer] Non-broadcast - got real node port from routing table: " + basePort);
                                } else {
                                    // If not found in the routing table, try to infer base port
                                    int connectionPort = Integer.parseInt(addressParts[1]);
                                    if (connectionPort > 10000) {
                                        // Assume it is a random ephemeral port; use default base port
                                        basePort = 8080; // Default base port
                                        System.out.println("[File Transfer] Non-broadcast - node not found in routing table, using default base port: " + basePort);
                                    } else {
                                        basePort = connectionPort;
                                        System.out.println("[File Transfer] Non-broadcast - node not found in routing table, using connection port: " + basePort);
                                    }
                                }
                            } catch (Exception e) {
                                // Node ID parsing failed; try connection port or infer base port
                                int connectionPort = Integer.parseInt(addressParts[1]);
                                if (connectionPort > 10000) {
                                    basePort = 8080; // Default base port
                                    System.out.println("[File Transfer] Non-broadcast - failed to parse node ID, using default base port: " + basePort);
                                } else {
                                    basePort = connectionPort;
                                    System.out.println("[File Transfer] Non-broadcast - failed to parse node ID, using connection port: " + basePort);
                                }
                            }
                        } else {
                            // If no target node ID, use the connection port
                            basePort = Integer.parseInt(addressParts[1]);
                            System.out.println("[File Transfer] Non-broadcast - no target node ID, using connection port: " + basePort);
                        }
                    } catch (NumberFormatException e) {
                        String errorMsg = "Invalid port: " + addressParts[1] + " (address: " + targetAddress + ")";
                        System.err.println("[File Transfer] " + errorMsg);
                        if (node.getMessageRouter().getMessageListener() != null) {
                            node.getMessageRouter().getMessageListener().onSystemMessage(
                                "File send failed: " + errorMsg);
                        }
                        return;
                    }
                }
                
                int targetPort = basePort + 1000; // File transfer port
                
                String sessionId = generateSessionId();
                
                System.out.println("[File Transfer] Start sending file to " + targetNodeId + " (" + host + ":" + targetPort + ")");
                System.out.println("[File Transfer] Original address: " + targetAddress + ", Normalized: " + normalizedAddress);
                System.out.println("[File Transfer] Parsed - Host: " + host + ", Base port: " + basePort + ", File transfer port: " + targetPort);
                System.out.println("[File Transfer] Preparing to connect: " + host + ":" + targetPort);
                
                try (Socket socket = new Socket(host, targetPort);
                     FileInputStream fileInput = new FileInputStream(file)) {
                    
                    // Get output stream
                    OutputStream outputStream = socket.getOutputStream();
                    
                    // Prepare transfer header
                    String header = String.format("SEND:%s:%s:%d:%s", sessionId, file.getName(), file.length(), savePath);
                    byte[] headerBytes = header.getBytes("UTF-8");
                    
                    // Send header length (4 bytes)
                    outputStream.write((headerBytes.length >> 24) & 0xFF);
                    outputStream.write((headerBytes.length >> 16) & 0xFF);
                    outputStream.write((headerBytes.length >> 8) & 0xFF);
                    outputStream.write(headerBytes.length & 0xFF);
                    
                    // Send header
                    outputStream.write(headerBytes);
                    outputStream.flush();
                    
                    System.out.println("[File Transfer] Sent header: " + header);
                    System.out.println("[File Transfer] Header length: " + headerBytes.length);
                    
                    // Send file data
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    long totalSent = 0;
                    
                    while ((bytesRead = fileInput.read(buffer)) != -1) {
                        outputStream.write(buffer, 0, bytesRead);
                        totalSent += bytesRead;
                        
                        // Show progress
                        int progress = (int) ((totalSent * 100) / file.length());
                        if (totalSent % (8192 * 10) == 0 || totalSent == file.length()) { // Print about every 80KB or upon completion
                            System.out.println("[File Transfer] Send progress: " + progress + "% (" + totalSent + "/" + file.length() + " bytes)");
                        }
                    }
                    
                    outputStream.flush();
                    System.out.println("[File Transfer] File sent: " + file.getName() + " (" + totalSent + " bytes)");
                    
                    // Wait for receiver confirmation
                    try {
                        System.out.println("[File Transfer] Waiting for receiver confirmation...");
                        // 5s timeout
                        socket.setSoTimeout(5000);
                        
                        // Give receiver some time to process and prepare confirmation
                        Thread.sleep(500);
                        
                        // Try to read confirmation
                        InputStream inputStream = socket.getInputStream();
                        byte[] confLengthBytes = new byte[4];
                        int confBytesRead = inputStream.read(confLengthBytes);
                        if (confBytesRead == -1) {
                            System.out.println("[File Transfer] Connection closed, file may have been received successfully");
                        } else if (confBytesRead == 4) {
                            int confirmationLength = ((confLengthBytes[0] & 0xFF) << 24) |
                                                  ((confLengthBytes[1] & 0xFF) << 16) |
                                                  ((confLengthBytes[2] & 0xFF) << 8) |
                                                  (confLengthBytes[3] & 0xFF);
                            
                            byte[] confirmationBytes = new byte[confirmationLength];
                            confBytesRead = inputStream.read(confirmationBytes);
                            if (confBytesRead == -1) {
                                System.out.println("[File Transfer] Connection closed while reading confirmation, file may have been received successfully");
                            } else if (confBytesRead == confirmationLength) {
                                String confirmation = new String(confirmationBytes, "UTF-8");
                                System.out.println("[File Transfer] Received confirmation: " + confirmation);
                            }
                        }
                    } catch (SocketTimeoutException e) {
                        System.out.println("[File Transfer] Confirmation timed out; reception may still have succeeded");
                    } catch (Exception e) {
                        System.err.println("[File Transfer] Error while reading confirmation: " + e.getMessage());
                    }
                    
                    // Notify GUI
                    if (node.getMessageRouter().getMessageListener() != null) {
                        node.getMessageRouter().getMessageListener().onSystemMessage(
                            "File sent: " + file.getName() + " → " + targetNodeId);
                    }
                    
                } catch (IOException e) {
                    String errorMsg = "Send file failed: " + e.getMessage() + " (target: " + host + ":" + targetPort + ")";
                    System.err.println("[File Transfer] " + errorMsg);
                    e.printStackTrace();
                    if (node.getMessageRouter().getMessageListener() != null) {
                        node.getMessageRouter().getMessageListener().onSystemMessage(
                            "File send failed: " + file.getName() + " → " + targetNodeId + " - " + e.getMessage());
                    }
                }
                
            } catch (Exception e) {
                System.err.println("File transfer exception: " + e.getMessage());
                e.printStackTrace();
            }
        });
    }
    
    /**
     * Receive file data using a binary protocol.
     */
    private void receiveFileWithBinaryProtocol(Socket socket, InputStream inputStream, String sessionId, String fileName, long fileSize, String savePath) {
        try {
            // Fix: if savePath is only a filename (no separators), use the default downloads directory
            String finalSavePath = savePath;
            File tempFile = new File(savePath);
            if (tempFile.getParent() == null) {
                // Create default downloads directory
                String defaultDownloadDir = "downloads";
                File downloadDir = new File(defaultDownloadDir);
                if (!downloadDir.exists()) {
                    downloadDir.mkdirs();
                }
                // Build full save path
                finalSavePath = defaultDownloadDir + File.separator + savePath;
            }
            
            System.out.println("[File Transfer] Start receiving file: " + fileName + " → " + finalSavePath);
            System.out.println("[File Transfer] Expected file size: " + fileSize + " bytes");
            
            // Create target file
            File targetFile = new File(finalSavePath);
            if (targetFile.getParentFile() != null) {
                targetFile.getParentFile().mkdirs();
            }
            
            try (FileOutputStream fileOutput = new FileOutputStream(targetFile)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                long totalReceived = 0;
                
                // Read file data directly from the input stream
                while (totalReceived < fileSize) {
                    int remainingBytes = (int) Math.min(buffer.length, fileSize - totalReceived);
                    bytesRead = inputStream.read(buffer, 0, remainingBytes);
                    
                    if (bytesRead == -1) {
                        System.err.println("[File Transfer] Connection closed unexpectedly, received: " + totalReceived + "/" + fileSize + " bytes");
                        break;
                    }
                    
                    fileOutput.write(buffer, 0, bytesRead);
                    totalReceived += bytesRead;
                    
                    // Show progress
                    int progress = (int) ((totalReceived * 100) / fileSize);
                    if (totalReceived % (8192 * 5) == 0 || totalReceived == fileSize) { // Print about every 40KB or upon completion
                        System.out.println("[File Transfer] Receive progress: " + progress + "% (" + totalReceived + "/" + fileSize + " bytes)");
                    }
                }
                
                fileOutput.flush();
                System.out.println("[File Transfer] File received: " + fileName + " (" + totalReceived + " bytes)");
                System.out.println("[File Transfer] Saved to: " + finalSavePath);
                
                // Verify file size
                if (totalReceived != fileSize) {
                    System.err.println("[File Transfer] Warning: received file size mismatch! Expected: " + fileSize + ", Actual: " + totalReceived);
                } else {
                    System.out.println("[File Transfer] File size verification passed");
                }
                
                // Verify the file actually exists
                if (targetFile.exists() && targetFile.length() == totalReceived) {
                    System.out.println("[File Transfer] File saved successfully, size: " + targetFile.length() + " bytes");
                    
                    // Send confirmation to the sender
                    try {
                        if (socket != null && !socket.isClosed()) {
                            OutputStream outputStream = socket.getOutputStream();
                            String confirmation = "FILE_RECEIVED:" + sessionId;
                            byte[] confirmationBytes = confirmation.getBytes("UTF-8");
                            outputStream.write((confirmationBytes.length >> 24) & 0xFF);
                            outputStream.write((confirmationBytes.length >> 16) & 0xFF);
                            outputStream.write((confirmationBytes.length >> 8) & 0xFF);
                            outputStream.write(confirmationBytes.length & 0xFF);
                            outputStream.write(confirmationBytes);
                            outputStream.flush();
                            System.out.println("[File Transfer] Sent confirmation: " + confirmation);
                            // Give the sender a moment to receive the confirmation
                            Thread.sleep(200);
                        }
                    } catch (Exception e) {
                        System.err.println("[File Transfer] Failed to send confirmation: " + e.getMessage());
                        // Even if confirmation fails, the file has been saved successfully
                        System.out.println("[File Transfer] Note: confirmation failed to send, but the file has been saved to: " + finalSavePath);
                    }
                } else {
                    System.err.println("[File Transfer] File save failed or size mismatch");
                }
                
                // Notify GUI
                if (node.getMessageRouter().getMessageListener() != null) {
                    node.getMessageRouter().getMessageListener().onSystemMessage(
                        "File received: " + fileName + " (saved to: " + finalSavePath + ")");
                }
                
                // Clean up session
                activeSessions.remove(sessionId);
                
            }
            
        } catch (Exception e) {
            System.err.println("Failed to receive file: " + e.getMessage());
            e.printStackTrace();
            if (node.getMessageRouter().getMessageListener() != null) {
                node.getMessageRouter().getMessageListener().onSystemMessage(
                    "File receive failed: " + fileName + " - " + e.getMessage());
            }
        }
    }
    
    /**
     * Create a file transfer session.
     */
    public void createTransferSession(String sessionId, String fileName, String savePath) {
        FileTransferSession session = new FileTransferSession(sessionId, fileName, savePath);
        activeSessions.put(sessionId, session);
        System.out.println("[File Transfer] Created transfer session: " + sessionId + " → " + savePath);
    }
    
    /**
     * Generate a session ID.
     */
    private String generateSessionId() {
        return "transfer_" + System.currentTimeMillis() + "_" + (int)(Math.random() * 1000);
    }
    
    /**
     * Get the file transfer port.
     */
    public int getFileTransferPort() {
        return fileTransferPort;
    }
    
    /**
     * File transfer session class.
     */
    private static class FileTransferSession {
        private final String sessionId;
        private final String fileName;
        private final String savePath;
        
        public FileTransferSession(String sessionId, String fileName, String savePath) {
            this.sessionId = sessionId;
            this.fileName = fileName;
            this.savePath = savePath;
        }
        
        public String getSessionId() { return sessionId; }
        public String getFileName() { return fileName; }
        public String getSavePath() { return savePath; }
    }
    
    // Compatibility method
    public void sendFileToAll(File file) {
        // Simplified implementation: send to the first connected node
        List<String> addresses = node.getNodeAddresses();
        if (!addresses.isEmpty()) {
            // Fix: send the original filename rather than trying to specify a save path
            // The receiver will decide where to save based on its own settings
            sendFile("broadcast", file, file.getName());
        }
    }
    
    public void acceptFileTransfer(String senderId, String fileName, String savePath) {
        System.out.println("Accept file transfer: " + fileName + " from " + senderId);
        
        // Notify the sender to start transferring the file
        transferExecutor.submit(() -> {
            try {
                // Ensure only the filename part is used
                String pureFileName = new File(fileName).getName();
                System.out.println("[File Transfer] Normalized filename: " + pureFileName);
                
                // Correct logic: send an acceptance message to the sender to request the file
                // Use the original filename because the sender stores files in pendingFiles with the original name
                String responseContent = "ACCEPT:" + fileName + ":" + savePath;
                // Use CHAT message type because MessageRouter processes file-transfer responses based on content prefix
                Message response = new Message(Message.Type.CHAT, 
                                             node.getNodeIdString(), 
                                             responseContent, 
                                             senderId);
                
                System.out.println("[File Transfer] Sending acceptance message to " + senderId);
                node.getMessageRouter().handleMessage(null, response);
                
            } catch (Exception e) {
                System.err.println("[File Transfer] Error while accepting file transfer: " + e.getMessage());
                e.printStackTrace();
            }
        });
    }
    
    public void rejectFileTransfer(String senderId, String fileName) {
        // Simplified implementation
        System.out.println("Reject file transfer: " + fileName + " from " + senderId);
    }
}
