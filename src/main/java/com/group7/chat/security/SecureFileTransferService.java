package com.group7.chat.security;

import javax.crypto.SecretKey;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Secure File Transfer Service — provides encrypted file transfer functionality.
 */
/*
 FEEDBACK: SECURITY RISK: Non-standard file transfer implementation
- This service opens raw sockets (ServerSocket + Socket) to send file bytes directly.
- SOCP v1.3 requires FILE_START, FILE_CHUNK, and FILE_END JSON frames with per-chunk hashes.
- This approach breaks protocol compatibility and skips chunk-level integrity checks.
- Fix: follow the SOCP file transfer spec: send FILE_START (manifest), FILE_CHUNK (base64 chunks + hash),
and FILE_END messages through the main JSON channel, or at least announce transfers using those frames.
 */

public class SecureFileTransferService {
    
    private final KeyManager keyManager;
    private final CryptoService cryptoService;
    private final int basePort;
    private ServerSocket serverSocket;
    private ExecutorService executorService;
    private boolean running = false;
    
    // File transfer session management
    private final ConcurrentHashMap<String, FileTransferSession> activeSessions = new ConcurrentHashMap<>();
    
    // File chunk size (64 KB)
    private static final int CHUNK_SIZE = 65536;
    
    /**
     * File transfer session
     */
    public static class FileTransferSession {
        private final String sessionId;
        private final String nodeId;
        private final String fileName;
        private final long fileSize;
        private final String fileHash;
        private final SecretKey encryptionKey;
        private long transferredBytes;
        private boolean completed;
        private long startTime;
        
        public FileTransferSession(String sessionId, String nodeId, String fileName, 
                                 long fileSize, String fileHash, SecretKey encryptionKey) {
            this.sessionId = sessionId;
            this.nodeId = nodeId;
            this.fileName = fileName;
            this.fileSize = fileSize;
            this.fileHash = fileHash;
            this.encryptionKey = encryptionKey;
            this.transferredBytes = 0;
            this.completed = false;
            this.startTime = System.currentTimeMillis();
        }
        
        // Getters
        public String getSessionId() { return sessionId; }
        public String getNodeId() { return nodeId; }
        public String getFileName() { return fileName; }
        public long getFileSize() { return fileSize; }
        public String getFileHash() { return fileHash; }
        public SecretKey getEncryptionKey() { return encryptionKey; }
        public long getTransferredBytes() { return transferredBytes; }
        public boolean isCompleted() { return completed; }
        public long getStartTime() { return startTime; }
        
        public void updateProgress(long bytes) {
            this.transferredBytes += bytes;
        }
        
        public void setCompleted(boolean completed) {
            this.completed = completed;
        }
        
        public double getProgress() {
            return fileSize > 0 ? (double) transferredBytes / fileSize : 0.0;
        }
        
        public long getElapsedTime() {
            return System.currentTimeMillis() - startTime;
        }
    }
    
    /**
     * File transfer result
     */
    public static class TransferResult {
        private final boolean success;
        private final String message;
        private final long transferredBytes;
        private final long duration;
        
        public TransferResult(boolean success, String message, long transferredBytes, long duration) {
            this.success = success;
            this.message = message;
            this.transferredBytes = transferredBytes;
            this.duration = duration;
        }
        
        public boolean isSuccess() { return success; }
        public String getMessage() { return message; }
        public long getTransferredBytes() { return transferredBytes; }
        public long getDuration() { return duration; }
    }
    
    public SecureFileTransferService(KeyManager keyManager, CryptoService cryptoService, int basePort) {
        this.keyManager = keyManager;
        this.cryptoService = cryptoService;
        this.basePort = basePort + 2000; // Use a different port range
        this.executorService = Executors.newCachedThreadPool();
    }
    
    /**
     * Start the secure file transfer service
     */
    public void start() throws IOException {
        if (running) return;
        
        serverSocket = new ServerSocket(basePort);
        /*
        FEEDBACK: SECURITY RISK: Opens extra unauthenticated port
        - The service starts another listening socket for file transfers but doesn't authenticate connections.
        - Any host can connect to this port and attempt file uploads/downloads.
        - Fix: restrict access by using an ephemeral session token or verifying the sender’s node ID
        through the main secured chat channel before accepting the socket.
        */

        running = true;
        
        // Start server listener thread
        executorService.submit(this::acceptConnections);
        
        System.out.println("[Secure File Transfer] Service started, port: " + basePort);
    }
    
    /**
     * Stop the secure file transfer service
     */
    public void stop() {
        running = false;
        
        try {
            if (serverSocket != null && !serverSocket.isClosed()) {
                serverSocket.close();
            }
        } catch (IOException e) {
            System.err.println("[Secure File Transfer] Failed to close server socket: " + e.getMessage());
        }
        
        executorService.shutdown();
        activeSessions.clear();
        
        System.out.println("[Secure File Transfer] Service stopped");
    }
    
    /**
     * Accept connections
     */
    private void acceptConnections() {
        while (running) {
            try {
                Socket clientSocket = serverSocket.accept();
                executorService.submit(() -> handleFileTransfer(clientSocket));
            } catch (IOException e) {
                if (running) {
                    System.err.println("[Secure File Transfer] Failed to accept connection: " + e.getMessage());
                }
            }
        }
    }
    
    /**
     * Send an encrypted file
     */
    public TransferResult sendSecureFile(String targetNodeId, String filePath, String savePath) {
        long startTime = System.currentTimeMillis();
        
        try {
            // Check file existence
            Path file = Paths.get(filePath);
            if (!Files.exists(file)) {
                return new TransferResult(false, "File not found: " + filePath, 0, 0);
            }
            
            // Ensure we have a session key
            SecretKey sessionKey = keyManager.getSessionKey(targetNodeId);
            if (sessionKey == null) {
                return new TransferResult(false, "No session key found for the target node", 0, 0);
            }
            
            // Compute file hash
            String fileHash = calculateFileHash(file);
            long fileSize = Files.size(file);
            String fileName = file.getFileName().toString();
            
            // Generate session ID
            String sessionId = generateSessionId();
            
            // Create transfer session
            FileTransferSession session = new FileTransferSession(
                sessionId, targetNodeId, fileName, fileSize, fileHash, sessionKey);
            activeSessions.put(sessionId, session);
            
            // Connect to the target node
            String targetAddress = getNodeAddress(targetNodeId);
            if (targetAddress == null) {
                return new TransferResult(false, "Unable to obtain target node address", 0, 0);
            }
            
            String[] addressParts = targetAddress.split(":");
            String host = addressParts[0];
            int port = Integer.parseInt(addressParts[1]) + 2000; // Secure file transfer port
            
            try (Socket socket = new Socket(host, port);
                 DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                 DataInputStream in = new DataInputStream(socket.getInputStream());
                 FileInputStream fileIn = new FileInputStream(file.toFile())) {
                
                // Send transfer header
                sendTransferHeader(out, sessionId, fileName, fileSize, fileHash, savePath);
                
                // Wait for confirmation
                String response = in.readUTF();
                if (!"READY".equals(response)) {
                    return new TransferResult(false, "Target node refused the file: " + response, 0, 0);
                }
                
                // Begin sending encrypted file data
                long totalSent = sendEncryptedFileData(out, fileIn, session);
                
                // Wait for completion confirmation
                String finalResponse = in.readUTF();
                boolean success = "SUCCESS".equals(finalResponse);
                
                long duration = System.currentTimeMillis() - startTime;
                activeSessions.remove(sessionId);
                
                if (success) {
                    System.out.println("[Secure File Transfer] File sent successfully: " + fileName + " (" + totalSent + " bytes)");
                    return new TransferResult(true, "File sent successfully", totalSent, duration);
                } else {
                    return new TransferResult(false, "File transfer verification failed: " + finalResponse, totalSent, duration);
                }
                
            }
            
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            System.err.println("[Secure File Transfer] Failed to send file: " + e.getMessage());
            return new TransferResult(false, "Send failed: " + e.getMessage(), 0, duration);
        }
    }
    
    /**
     * Handle a file transfer connection
     */
    private void handleFileTransfer(Socket clientSocket) {
        try (DataInputStream in = new DataInputStream(clientSocket.getInputStream());
             DataOutputStream out = new DataOutputStream(clientSocket.getOutputStream())) {
            
            // Receive transfer header
            String headerData = in.readUTF();
            FileTransferHeader header = parseTransferHeader(headerData);
            
            if (header == null) {
                out.writeUTF("ERROR:Invalid header");
                return;
            }
            
            // Validate session key
            SecretKey sessionKey = keyManager.getSessionKey(header.senderId);
            /*
            FEEDBACK: SECURITY RISK: No authentication for sender before file transfer
            - The receiver trusts the header data and only checks if a session key exists.
            - There’s no verification that the connecting socket really belongs to that sender.
            - Fix: require a signed FILE_START message or perform a signature check using the sender’s public key
            before receiving any file data.
            */

            if (sessionKey == null) {
                out.writeUTF("ERROR:No session key");
                return;
            }
            
            // Create receive session
            FileTransferSession session = new FileTransferSession(
                header.sessionId, header.senderId, header.fileName, 
                header.fileSize, header.fileHash, sessionKey);
            activeSessions.put(header.sessionId, session);
            
            // Acknowledge readiness to receive
            out.writeUTF("READY");
            
            // Receive encrypted file data
            TransferResult result = receiveEncryptedFileData(in, header, session);
            
            // Send final result
            out.writeUTF(result.isSuccess() ? "SUCCESS" : "ERROR:" + result.getMessage());
            
            activeSessions.remove(header.sessionId);
            
            if (result.isSuccess()) {
                System.out.println("[Secure File Transfer] File received successfully: " + header.fileName);
            } else {
                System.err.println("[Secure File Transfer] File reception failed: " + result.getMessage());
            }
            
        } catch (Exception e) {
            System.err.println("[Secure File Transfer] Failed to handle file transfer: " + e.getMessage());
        } finally {
            try {
                clientSocket.close();
            } catch (IOException e) {
                // Ignore close exceptions
            }
        }
    }
    
    /**
     * Send transfer header
     */
    private void sendTransferHeader(DataOutputStream out, String sessionId, String fileName, 
                                  long fileSize, String fileHash, String savePath) throws Exception {
        String headerData = String.join(":", 
            sessionId, 
            keyManager.getNodeId(), 
            fileName, 
            String.valueOf(fileSize), 
            fileHash, 
            savePath
        );
        
        out.writeUTF(headerData);
    }
    
    /**
     * Transfer header class
     */
    private static class FileTransferHeader {
        final String sessionId;
        final String senderId;
        final String fileName;
        final long fileSize;
        final String fileHash;
        final String savePath;
        
        FileTransferHeader(String sessionId, String senderId, String fileName, 
                          long fileSize, String fileHash, String savePath) {
            this.sessionId = sessionId;
            this.senderId = senderId;
            this.fileName = fileName;
            this.fileSize = fileSize;
            this.fileHash = fileHash;
            this.savePath = savePath;
        }
    }
    
    /**
     * Parse transfer header
     */
    private FileTransferHeader parseTransferHeader(String headerData) {
        try {
            String[] parts = headerData.split(":", 6);
            if (parts.length != 6) {
                return null;
            }
            
            return new FileTransferHeader(
                parts[0], // sessionId
                parts[1], // senderId
                parts[2], // fileName
                Long.parseLong(parts[3]), // fileSize
                parts[4], // fileHash
                parts[5]  // savePath
            );
        } catch (Exception e) {
            System.err.println("[Secure File Transfer] Failed to parse transfer header: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Send encrypted file data
     */
    private long sendEncryptedFileData(DataOutputStream out, FileInputStream fileIn, 
                                     FileTransferSession session) throws Exception {
        byte[] buffer = new byte[CHUNK_SIZE];
        long totalSent = 0;
        int bytesRead;
        
        while ((bytesRead = fileIn.read(buffer)) != -1) {
            // Create actual chunk (may be smaller than the buffer)
            byte[] chunk = new byte[bytesRead];
            System.arraycopy(buffer, 0, chunk, 0, bytesRead);
            
            // Encrypt the chunk
            CryptoService.EncryptionResult encryptedChunk = 
                cryptoService.encryptWithAES(chunk, session.getEncryptionKey());
            
            // Send IV and encrypted data length + data
            byte[] encryptedData = encryptedChunk.getEncryptedData();
            byte[] iv = encryptedChunk.getIv();
            
            out.writeInt(iv.length);
            out.write(iv);
            out.writeInt(encryptedData.length);
            out.write(encryptedData);
            
            totalSent += bytesRead;
            session.updateProgress(bytesRead);
            
            // Log progress
            if (totalSent % (CHUNK_SIZE * 10) == 0 || totalSent == session.getFileSize()) {
                double progress = session.getProgress() * 100;
                System.out.printf("[Secure File Transfer] Send progress: %.1f%% (%d/%d bytes)%n", 
                    progress, totalSent, session.getFileSize());
            }
        }
        /*
        FEEDBACK: SECURITY WARNING: No per-chunk integrity verification
        - Chunks are encrypted and sent but not hashed individually.
        - Only a final hash is checked at the end, so corruption in the middle could go unnoticed until completion.
        - Fix: include a SHA-256 hash for each chunk and verify it on the receiver side as defined in the SOCP FILE_CHUNK format.
        */
        return totalSent;
    }
    
    /**
     * Receive encrypted file data
     */
    private TransferResult receiveEncryptedFileData(DataInputStream in, FileTransferHeader header, 
                                                  FileTransferSession session) {
        try {
            // Create destination directory
            Path savePath = Paths.get(header.savePath);
            Files.createDirectories(savePath.getParent());
            
            try (FileOutputStream fileOut = new FileOutputStream(savePath.toFile())) {
                long totalReceived = 0;
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                
                while (totalReceived < header.fileSize) {
                    // Receive IV
                    int ivLength = in.readInt();
                    byte[] iv = new byte[ivLength];
                    in.readFully(iv);
                    
                    // Receive encrypted data
                    int dataLength = in.readInt();
                    byte[] encryptedData = new byte[dataLength];
                    in.readFully(encryptedData);
                    
                    // Decrypt the chunk
                    CryptoService.EncryptionResult encryptionResult = 
                        new CryptoService.EncryptionResult(encryptedData, iv);
                    byte[] decryptedChunk = cryptoService.decryptWithAESToBytes(
                        encryptionResult, session.getEncryptionKey());
                    
                    // Write to file and update hash
                    fileOut.write(decryptedChunk);
                    digest.update(decryptedChunk);
                    
                    totalReceived += decryptedChunk.length;
                    session.updateProgress(decryptedChunk.length);
                    
                    // Log progress
                    if (totalReceived % (CHUNK_SIZE * 10) == 0 || totalReceived == header.fileSize) {
                        double progress = session.getProgress() * 100;
                        System.out.printf("[Secure File Transfer] Receive progress: %.1f%% (%d/%d bytes)%n", 
                            progress, totalReceived, header.fileSize);
                    }
                }
                
                // Verify file integrity
                String receivedHash = Base64.getEncoder().encodeToString(digest.digest());
                if (!receivedHash.equals(header.fileHash)) {
                    /*
                    * FEEDBACK: SECURITY WARNING: Integrity check only at end of transfer
                    - Only compares one final SHA-256 hash after the entire file is received.
                    - This means any modified or dropped chunk isn’t detected until completion.
                    - Fix: verify every FILE_CHUNK hash as it arrives, and confirm each chunk’s order and total count like in SOCP spec.
                    */

                    Files.deleteIfExists(savePath); // delete corrupted file
                    return new TransferResult(false, "File hash verification failed", totalReceived, 
                        System.currentTimeMillis() - session.getStartTime());
                }
                
                session.setCompleted(true);
                return new TransferResult(true, "File received successfully", totalReceived, 
                    System.currentTimeMillis() - session.getStartTime());
            }
            
        } catch (Exception e) {
            return new TransferResult(false, "Receive failed: " + e.getMessage(), 
                session.getTransferredBytes(), System.currentTimeMillis() - session.getStartTime());
        }
    }
    
    /**
     * Compute file hash
     */
    private String calculateFileHash(Path filePath) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        
        try (FileInputStream fis = new FileInputStream(filePath.toFile())) {
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = fis.read(buffer)) != -1) {
                digest.update(buffer, 0, bytesRead);
            }
        }
        
        return Base64.getEncoder().encodeToString(digest.digest());
    }
    
    /**
     * Generate a session ID
     */
    private String generateSessionId() {
        try {
            byte[] randomBytes = cryptoService.generateRandomBytes(16);
            return Base64.getEncoder().encodeToString(randomBytes).substring(0, 22);
        } catch (Exception e) {
            return "session_" + System.currentTimeMillis();
        }
    }
    
    /**
     * Get node address (needs to integrate with the existing system)
     */
    private String getNodeAddress(String nodeId) {
        // This needs to integrate with the existing node address resolution system
        // Temporarily return localhost for testing
        return "localhost:8080"; // needs real implementation
        /*
        FEEDBACK: SECURITY RISK: Hardcoded and unverified node address
        - This method just returns "localhost:8080" instead of resolving the real node location.
        - This breaks communication with other peers and is not secure because it ignores the routing table.
        - Fix: integrate proper node address lookup and verify that the resolved address actually matches
        the node's identity before connecting.
        */

    }
    
    /**
     * Get an active transfer session
     */
    public FileTransferSession getActiveSession(String sessionId) {
        return activeSessions.get(sessionId);
    }
    
    /**
     * Get all active sessions
     */
    public java.util.Collection<FileTransferSession> getAllActiveSessions() {
        return activeSessions.values();
    }
    
    /**
     * Cancel a transfer session
     */
    public boolean cancelTransfer(String sessionId) {
        FileTransferSession session = activeSessions.remove(sessionId);
        if (session != null) {
            System.out.println("[Secure File Transfer] Cancel transfer session: " + sessionId);
            return true;
        }
        return false;
    }
}
