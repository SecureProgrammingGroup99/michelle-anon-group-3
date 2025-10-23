package com.group7.chat.security;

import com.group7.chat.Message;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Secure Message Handler — responsible for encrypting and decrypting messages.
 */
public class SecureMessageHandler {
    
    private final KeyManager keyManager;
    private final CryptoService cryptoService;
    private final AuthenticationService authenticationService;
    
    public SecureMessageHandler(KeyManager keyManager, CryptoService cryptoService, AuthenticationService authenticationService) {
        this.keyManager = keyManager;
        this.cryptoService = cryptoService;
        this.authenticationService = authenticationService;
    }
    
    /**
     * Secure message wrapper.
     */
    public static class SecureMessage {
        private final String senderId;
        private final String encryptedContent;
        private final String signature;
        private final long timestamp;
        private final String messageId;
        
        public SecureMessage(String senderId, String encryptedContent, String signature, long timestamp, String messageId) {
            this.senderId = senderId;
            this.encryptedContent = encryptedContent;
            this.signature = signature;
            this.timestamp = timestamp;
            this.messageId = messageId;
        }
        
        public String getSenderId() { return senderId; }
        public String getEncryptedContent() { return encryptedContent; }
        public String getSignature() { return signature; }
        public long getTimestamp() { return timestamp; }
        public String getMessageId() { return messageId; }
        
        /**
         * Convert to transport format.
         */
        public String toTransportFormat() {
            return String.join(":", 
                senderId, 
                encryptedContent, 
                signature, 
                String.valueOf(timestamp),
                messageId
            );
        }
        
        /**
         * Create SecureMessage from transport format.
         */
        public static SecureMessage fromTransportFormat(String transportData) {
            String[] parts = transportData.split(":", 5);
            if (parts.length != 5) {
                throw new IllegalArgumentException("Invalid secure message format");
            }
            
            return new SecureMessage(
                parts[0],  // senderId
                parts[1],  // encryptedContent
                parts[2],  // signature
                Long.parseLong(parts[3]), // timestamp
                parts[4]   // messageId
            );
        }
    }
    

    
    /**
     * Encrypt a message.
     */
    public SecureMessage encryptMessage(String content, String targetNodeId) throws Exception {
        // Fetch the session key
        SecretKey sessionKey = keyManager.getSessionKey(targetNodeId);
        if (sessionKey == null) {
            throw new IllegalStateException("No session key found with node " + targetNodeId);
        }
        
        // Create message metadata
        long timestamp = System.currentTimeMillis();
        String messageId = generateMessageId();
        String senderId = keyManager.getNodeId();
        
        // Build full message payload (content + metadata)
        String fullContent = createFullMessageContent(content, timestamp, messageId);
        
        // Encrypt the message content with AES
        CryptoService.EncryptionResult encryptionResult = cryptoService.encryptWithAES(fullContent, sessionKey);
        /*
        FEEDBACK: SECURITY RISK: Non-compliant encryption method
        - This method uses AES-GCM with session keys for message encryption.
        - SOCP v1.3 changed to RSA-only (RSA-4096 OAEP) for end-to-end encryption.
        - Using AES here breaks protocol compatibility and adds unnecessary key exchange logic.
        - Fix: replace AES with direct RSA-4096 OAEP encryption of the message content,
        or at least document this as a deviation and ensure the AES setup follows SOCP security rules.
        */

        String encryptedContent = encryptionResult.toBase64String();
        
        // Create a digital signature
        byte[] contentBytes = fullContent.getBytes(StandardCharsets.UTF_8);
        byte[] signatureBytes = cryptoService.sign(contentBytes, keyManager.getNodePrivateKey());
        String signature = Base64.getEncoder().encodeToString(signatureBytes);
        
        System.out.println("[SecureMsg] Encrypting message to: " + targetNodeId);
        
        return new SecureMessage(senderId, encryptedContent, signature, timestamp, messageId);
    }
    
    /**
     * Decrypt a message (from a Message object).
     */
    public Message decryptMessage(Message message, String senderNodeId) throws Exception {
        if (!message.isSecureMessage()) {
            throw new IllegalArgumentException("Not a secure message");
        }
        
        // Parse secure message payload
        SecureMessage secureMessage = SecureMessage.fromTransportFormat(message.getContent());
        
        // Decrypt
        String decryptedContent = decryptMessage(secureMessage);
        
        // Build decrypted Message
        return new Message(message.getType(), senderNodeId, decryptedContent, message.getTargetId());
    }
    
    /**
     * Decrypt a secure message.
     */
    public String decryptMessage(SecureMessage secureMessage) throws Exception {
        String senderId = secureMessage.getSenderId();
        
        // Fetch the session key
        SecretKey sessionKey = keyManager.getSessionKey(senderId);
        if (sessionKey == null) {
            throw new IllegalStateException("No session key found with node " + senderId);
        }
        
        // Decrypt content
        CryptoService.EncryptionResult encryptionResult = 
            CryptoService.EncryptionResult.fromBase64String(secureMessage.getEncryptedContent());
        String fullContent = cryptoService.decryptWithAES(encryptionResult, sessionKey);
        
        // Verify signature
        byte[] contentBytes = fullContent.getBytes(StandardCharsets.UTF_8);
        byte[] signatureBytes = Base64.getDecoder().decode(secureMessage.getSignature());
        
        // Get sender public key
        java.security.PublicKey senderPublicKey = keyManager.getPublicKey(senderId);
        if (senderPublicKey == null) {
            throw new IllegalStateException("Public key for sender " + senderId + " not found");
        }
        
        // Verify
        boolean signatureValid = cryptoService.verifySignature(contentBytes, signatureBytes, senderPublicKey);
        if (!signatureValid) {
            throw new SecurityException("Message signature verification failed");
        }
        
        // Parse actual content
        String actualContent = parseMessageContent(fullContent, secureMessage.getTimestamp(), secureMessage.getMessageId());
        
        System.out.println("[SecureMsg] Successfully decrypted message from " + senderId);
        
        return actualContent;
    }
    
    /**
     * Encrypt a group-chat message.
     */
    public Message encryptGroupMessage(String content, String groupId) throws Exception {
        // Build special format for group messages
        long timestamp = System.currentTimeMillis();
        String messageId = generateMessageId();
        String senderId = keyManager.getNodeId();
        
        // Group chat: sign with sender's private key, but do not encrypt content (broadcast).
        // In production, you might use a group key mechanism instead.
        String fullContent = createFullMessageContent(content, timestamp, messageId);
        
        // Create signature
        byte[] contentBytes = fullContent.getBytes(StandardCharsets.UTF_8);
        byte[] signatureBytes = cryptoService.sign(contentBytes, keyManager.getNodePrivateKey());
        String signature = Base64.getEncoder().encodeToString(signatureBytes);
        
        // Build secure group message format
        String secureContent = "SECURE_GROUP:" + senderId + ":" + 
                              Base64.getEncoder().encodeToString(fullContent.getBytes(StandardCharsets.UTF_8)) + 
                              ":" + signature + ":" + timestamp + ":" + messageId;
        
        System.out.println("[SecureMsg] Creating secure group message");
        
        return new Message(Message.Type.CHAT, senderId, secureContent);
    }
    
    /**
     * Decrypt a group-chat message.
     */
    public String decryptGroupMessage(Message message) throws Exception {
        String content = message.getContent();
        
        if (!content.startsWith("SECURE_GROUP:")) {
            // Not a secure group message; return as-is
            return content;
        }
        
        String[] parts = content.split(":", 6);
        if (parts.length != 6) {
            throw new IllegalArgumentException("Invalid secure group message format");
        }
        
        String senderId = parts[1];
        String encodedContent = parts[2];
        String signature = parts[3];
        long timestamp = Long.parseLong(parts[4]);
        String messageId = parts[5];
        
        // Decode payload
        byte[] contentBytes = Base64.getDecoder().decode(encodedContent);
        String fullContent = new String(contentBytes, StandardCharsets.UTF_8);
        
        // Verify signature
        byte[] signatureBytes = Base64.getDecoder().decode(signature);
        java.security.PublicKey senderPublicKey = keyManager.getPublicKey(senderId);
        
        if (senderPublicKey == null) {
            throw new IllegalStateException("Public key for sender " + senderId + " not found");
        }
        
        boolean signatureValid = cryptoService.verifySignature(contentBytes, signatureBytes, senderPublicKey);
        if (!signatureValid) {
            throw new SecurityException("Group message signature verification failed");
        }
        
        // Parse actual content
        String actualContent = parseMessageContent(fullContent, timestamp, messageId);
        
        System.out.println("[SecureMsg] Successfully verified group message from " + senderId);
        
        return actualContent;
    }
    
    /**
     * Build the full message content (with metadata).
     */
    private String createFullMessageContent(String content, long timestamp, String messageId) {
        return String.join("|", 
            content, 
            String.valueOf(timestamp), 
            messageId,
            keyManager.getNodeId()
        );
    }
    
    /**
     * Parse the message content.
     */
    private String parseMessageContent(String fullContent, long expectedTimestamp, String expectedMessageId) {
        String[] parts = fullContent.split("\\|", 4);
        if (parts.length != 4) {
            throw new IllegalArgumentException("Invalid message payload format");
        }
        
        String content = parts[0];
        long timestamp = Long.parseLong(parts[1]);
        String messageId = parts[2];
        String senderId = parts[3];
        
        // Validate timestamp (replay protection)
        long currentTime = System.currentTimeMillis();
        if (Math.abs(currentTime - timestamp) > 300000) { // 5 minutes tolerance
            throw new SecurityException("Invalid message timestamp (possible replay attack)");
        }
        
        // Validate message ID
        if (!messageId.equals(expectedMessageId)) {
            throw new SecurityException("Message ID mismatch");
        }
        
        return content;
    }
    
    /**
     * Generate a unique message ID.
     */
    private String generateMessageId() {
        try {
            byte[] randomBytes = cryptoService.generateRandomBytes(8);
            long timestamp = System.currentTimeMillis();
            String combined = timestamp + ":" + Base64.getEncoder().encodeToString(randomBytes);
            return cryptoService.hashString(combined).substring(0, 16);
        } catch (Exception e) {
            // Fallback
            return String.valueOf(System.currentTimeMillis()) + "_" + 
                   String.valueOf(System.nanoTime()).substring(8);
        }
    }
    
    /**
     * Verify message integrity.
     */
    public boolean verifyMessageIntegrity(SecureMessage secureMessage) {
        try {
            decryptMessage(secureMessage);
            return true;
        } catch (Exception e) {
            System.err.println("[SecureMsg] Message integrity verification failed: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Check if we can send a secure message.
     */
    public boolean canSendSecureMessage(String targetNodeId) {
        return keyManager.getSessionKey(targetNodeId) != null && 
               keyManager.getPublicKey(targetNodeId) != null;
    }
    
    /**
     * Check if we can receive a secure message.
     */
    public boolean canReceiveSecureMessage(String senderNodeId) {
        return keyManager.getSessionKey(senderNodeId) != null && 
               keyManager.getPublicKey(senderNodeId) != null;
    }
    
    /**
     * Get encryption status for a node.
     */
    public String getEncryptionStatus(String nodeId) {
        boolean hasSessionKey = keyManager.getSessionKey(nodeId) != null;
        boolean hasPublicKey = keyManager.getPublicKey(nodeId) != null;
        
        if (hasSessionKey && hasPublicKey) {
            return "Fully Encrypted";
        } else if (hasPublicKey) {
            return "Key Exchange Required";
        } else {
            return "Unencrypted";
        }
    }
    
    /**
     * Initiate a key exchange.
     */
    public boolean initiateKeyExchange(String targetNodeId) {
        try {
            // Check whether the target node's public key is known
            if (!keyManager.hasPublicKey(targetNodeId)) {
                System.err.println("[KeyX] Missing public key for node: " + targetNodeId);
                return false;
            }
            
            // Generate a session key
            SecretKey sessionKey = keyManager.generateSessionKey();
            
            // Store the session key
            keyManager.storeSessionKey(targetNodeId, sessionKey);
            
            System.out.println("[KeyX] Successfully established a session key with node " + targetNodeId);
            return true;
            
        } catch (Exception e) {
            System.err.println("[KeyX] Failed: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Encrypt a message (from a Message object).
     */
    public Message encryptMessage(Message message, String targetNodeId) {
        try {
            // Check if we can send a secure message
            if (!canSendSecureMessage(targetNodeId)) {
                System.err.println("[SecureMsg] Cannot send secure message to " + targetNodeId);
                return null;
            }
            
            // Encrypt message content
            SecureMessage secureMessage = encryptMessage(message.getContent(), targetNodeId);
            
            // Build secure Message
            Message encryptedMessage = new Message(
                Message.Type.SECURE_MESSAGE,
                message.getSenderId(),
                secureMessage.toTransportFormat(),
                message.getTargetId()
            );
            
            return encryptedMessage;
            
        } catch (Exception e) {
            System.err.println("[SecureMsg] Encryption failed: " + e.getMessage());
            return null;
        }
    }
}
