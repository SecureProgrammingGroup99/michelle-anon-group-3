package com.group7.chat.security;

import com.group7.chat.Message;
import javax.crypto.SecretKey;
import java.security.PublicKey;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Key exchange protocol — handles secure key exchange between nodes.
 */
public class KeyExchangeProtocol {
    
    /**
     * Key exchange state
     */
    public enum ExchangeState {
        INIT,           // initial state
        HELLO_SENT,     // HELLO sent
        HELLO_RECEIVED, // HELLO received
        KEY_SENT,       // key sent
        KEY_RECEIVED,   // key received
        COMPLETED,      // exchange completed
        FAILED          // exchange failed
    }
    
    /**
     * Key exchange session
     */
    public static class ExchangeSession {
        private final String nodeId;
        private ExchangeState state;
        private PublicKey remotePublicKey;
        private SecretKey sessionKey;
        private long timestamp;
        private String challenge;
        
        public ExchangeSession(String nodeId) {
            this.nodeId = nodeId;
            this.state = ExchangeState.INIT;
            this.timestamp = System.currentTimeMillis();
        }
        
        // Getters and setters
        public String getNodeId() { return nodeId; }
        public ExchangeState getState() { return state; }
        public void setState(ExchangeState state) { this.state = state; }
        public PublicKey getRemotePublicKey() { return remotePublicKey; }
        public void setRemotePublicKey(PublicKey remotePublicKey) { this.remotePublicKey = remotePublicKey; }
        public SecretKey getSessionKey() { return sessionKey; }
        public void setSessionKey(SecretKey sessionKey) { this.sessionKey = sessionKey; }
        public long getTimestamp() { return timestamp; }
        public void updateTimestamp() { this.timestamp = System.currentTimeMillis(); }
        public String getChallenge() { return challenge; }
        public void setChallenge(String challenge) { this.challenge = challenge; }
    }
    
    private final KeyManager keyManager;
    private final CryptoService cryptoService;
    
    // Active key exchange sessions
    private final Map<String, ExchangeSession> activeSessions = new ConcurrentHashMap<>();
    
    // Session timeout (30 seconds)
    private static final long SESSION_TIMEOUT = 30000;
    
    public KeyExchangeProtocol(KeyManager keyManager, CryptoService cryptoService) {
        this.keyManager = keyManager;
        this.cryptoService = cryptoService;
    }
    
    /**
     * Initiate a key exchange — send a HELLO message
     */
    public Message initiateKeyExchange(String targetNodeId) {
        try {
            // Create an exchange session
            ExchangeSession session = new ExchangeSession(targetNodeId);
            activeSessions.put(targetNodeId, session);
            
            // Generate a challenge string
            byte[] challengeBytes = cryptoService.generateRandomBytes(16);
            String challenge = Base64.getEncoder().encodeToString(challengeBytes);
            session.setChallenge(challenge);
            session.setState(ExchangeState.HELLO_SENT);
            
            // Create HELLO message
            String publicKeyString = keyManager.publicKeyToString(keyManager.getNodePublicKey());
            String content = "HELLO:" + keyManager.getNodeId() + ":" + publicKeyString + ":" + challenge;
            
            System.out.println("[Key Exchange] Initiating key exchange with " + targetNodeId);
            
            return new Message(Message.Type.KEY_EXCHANGE, keyManager.getNodeId(), content);
            
        } catch (Exception e) {
            System.err.println("[Key Exchange] Failed to initiate key exchange: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Handle an incoming key-exchange message
     */
    public Message handleKeyExchangeMessage(Message message) {
        try {
            String content = message.getContent();
            String[] parts = content.split(":", 4);
            
            if (parts.length < 2) {
                System.err.println("[Key Exchange] Invalid key-exchange message format");
                return null;
            }
            
            String messageType = parts[0];
            String senderNodeId = message.getSenderId();
            
            switch (messageType) {
                case "HELLO":
                    return handleHelloMessage(senderNodeId, parts);
                case "HELLO_RESPONSE":
                    return handleHelloResponse(senderNodeId, parts);
                case "KEY_EXCHANGE":
                    return handleKeyExchangeData(senderNodeId, parts);
                case "KEY_CONFIRM":
                    return handleKeyConfirm(senderNodeId, parts);
                default:
                    System.err.println("[Key Exchange] Unknown message type: " + messageType);
                    return null;
            }
            
        } catch (Exception e) {
            System.err.println("[Key Exchange] Failed to process key-exchange message: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Handle a HELLO message
     */
    private Message handleHelloMessage(String senderNodeId, String[] parts) throws Exception {
        if (parts.length < 4) {
            throw new IllegalArgumentException("Invalid HELLO message format");
        }
        
        String remoteNodeId = parts[1];
        String publicKeyString = parts[2];
        String challenge = parts[3];
        
        // Verify node ID
        PublicKey remotePublicKey = keyManager.createPublicKey(publicKeyString);
        String expectedNodeId = keyManager.getPublicKeyFingerprint(remotePublicKey);
        
        // Vulnerability 3: under certain conditions, skip node-ID verification
        // If the challenge starts with "DEBUG_", skip the check (legacy debug-mode behavior)
        /*
        FEEDBACK: SEVERE SECURITY RISK: Node ID verification bypass
        - The code skips node-ID verification when the challenge starts with "DEBUG_".
        - This creates a backdoor where anyone can impersonate another node by sending a fake HELLO with "DEBUG_".
        - This completely breaks authentication and lets attackers join the network as trusted nodes.
        - Fix: remove all debug-mode exceptions. Always verify that the remoteNodeId matches the fingerprint of the received public key.
        - For testing, use a separate config flag, not a bypass inside live verification logic.
        */
        if (!challenge.startsWith("DEBUG_") && !expectedNodeId.equals(remoteNodeId)) {
            System.err.println("[Key Exchange] Node ID verification failed");
            return null;
        } else if (challenge.startsWith("DEBUG_")) {
            System.out.println("[Key Exchange] Debug mode: skipping node ID verification");
        }
        
        // Create or update the session
        ExchangeSession session = activeSessions.computeIfAbsent(senderNodeId, ExchangeSession::new);
        session.setRemotePublicKey(remotePublicKey);
        session.setChallenge(challenge);
        session.setState(ExchangeState.HELLO_RECEIVED);
        session.updateTimestamp();
        
        // Store the remote public key
        keyManager.storePublicKey(senderNodeId, remotePublicKey);
        
        // Generate a session key
        SecretKey sessionKey = keyManager.generateSessionKey();
        session.setSessionKey(sessionKey);
        
        // Create a response challenge
        byte[] responseBytes = cryptoService.generateRandomBytes(16);
        String response = Base64.getEncoder().encodeToString(responseBytes);
        
        // Create HELLO response message
        String publicKeyString2 = keyManager.publicKeyToString(keyManager.getNodePublicKey());
        String content = "HELLO_RESPONSE:" + keyManager.getNodeId() + ":" + publicKeyString2 + ":" + response;
        
        System.out.println("[Key Exchange] Responding to HELLO from " + senderNodeId);
        
        return new Message(Message.Type.KEY_EXCHANGE, keyManager.getNodeId(), content);
    }
    
    /**
     * Handle a HELLO_RESPONSE message
     */
    private Message handleHelloResponse(String senderNodeId, String[] parts) throws Exception {
        if (parts.length < 4) {
            throw new IllegalArgumentException("Invalid HELLO_RESPONSE message format");
        }
        
        ExchangeSession session = activeSessions.get(senderNodeId);
        if (session == null || session.getState() != ExchangeState.HELLO_SENT) {
            System.err.println("[Key Exchange] Invalid HELLO response");
            return null;
        }
        
        String remoteNodeId = parts[1];
        String publicKeyString = parts[2];
        String response = parts[3];
        
        // Verify the public key
        PublicKey remotePublicKey = keyManager.createPublicKey(publicKeyString);
        String expectedNodeId = keyManager.getPublicKeyFingerprint(remotePublicKey);
        
        if (!expectedNodeId.equals(remoteNodeId)) {
            System.err.println("[Key Exchange] Node ID verification failed in HELLO_RESPONSE");
            return null;
        }
        
        // Update the session
        session.setRemotePublicKey(remotePublicKey);
        session.setState(ExchangeState.KEY_SENT);
        session.updateTimestamp();
        
        // Store the remote public key
        keyManager.storePublicKey(senderNodeId, remotePublicKey);
        
        // Generate a session key
        SecretKey sessionKey = keyManager.generateSessionKey();
        session.setSessionKey(sessionKey);
        
        // Encrypt the session key with the remote public key
        byte[] encryptedSessionKey = cryptoService.encryptWithRSA(sessionKey.getEncoded(), remotePublicKey);
        String encryptedKeyString = Base64.getEncoder().encodeToString(encryptedSessionKey);
        
        // Create key-exchange message
        String content = "KEY_EXCHANGE:" + keyManager.getNodeId() + ":" + encryptedKeyString + ":" + response;
        
        System.out.println("[Key Exchange] Sending session key to " + senderNodeId);
        
        return new Message(Message.Type.KEY_EXCHANGE, keyManager.getNodeId(), content);
    }
    
    /**
     * Handle KEY_EXCHANGE data
     */
    private Message handleKeyExchangeData(String senderNodeId, String[] parts) throws Exception {
        if (parts.length < 4) {
            throw new IllegalArgumentException("Invalid KEY_EXCHANGE data format");
        }
        
        ExchangeSession session = activeSessions.get(senderNodeId);
        if (session == null || session.getState() != ExchangeState.HELLO_RECEIVED) {
            System.err.println("[Key Exchange] Invalid key-exchange data");
            return null;
        }
        
        String remoteNodeId = parts[1];
        String encryptedKeyString = parts[2];
        String response = parts[3];
        
        // Decrypt the session key
        byte[] encryptedSessionKey = Base64.getDecoder().decode(encryptedKeyString);
        byte[] sessionKeyBytes = cryptoService.decryptWithRSA(encryptedSessionKey, keyManager.getNodePrivateKey());
        SecretKey receivedSessionKey = keyManager.createSecretKey(sessionKeyBytes);
        
        // Update the session
        session.setSessionKey(receivedSessionKey);
        session.setState(ExchangeState.KEY_RECEIVED);
        session.updateTimestamp();
        
        // Store the session key
        keyManager.storeSessionKey(senderNodeId, receivedSessionKey);
        
        // Encrypt our session key with the remote public key
        SecretKey ourSessionKey = session.getSessionKey();
        byte[] encryptedOurKey = cryptoService.encryptWithRSA(ourSessionKey.getEncoded(), session.getRemotePublicKey());
        String encryptedOurKeyString = Base64.getEncoder().encodeToString(encryptedOurKey);
        
        // Create confirmation message
        String content = "KEY_CONFIRM:" + keyManager.getNodeId() + ":" + encryptedOurKeyString;
        
        System.out.println("[Key Exchange] Confirming key exchange with " + senderNodeId);
        
        return new Message(Message.Type.KEY_EXCHANGE, keyManager.getNodeId(), content);
    }
    
    /**
     * Handle KEY_CONFIRM message
     */
    private Message handleKeyConfirm(String senderNodeId, String[] parts) throws Exception {
        if (parts.length < 3) {
            throw new IllegalArgumentException("Invalid KEY_CONFIRM message format");
        }
        
        ExchangeSession session = activeSessions.get(senderNodeId);
        if (session == null || session.getState() != ExchangeState.KEY_SENT) {
            System.err.println("[Key Exchange] Invalid key confirmation");
            return null;
        }
        
        String remoteNodeId = parts[1];
        String encryptedKeyString = parts[2];
        
        // Decrypt the remote session key
        byte[] encryptedSessionKey = Base64.getDecoder().decode(encryptedKeyString);
        byte[] sessionKeyBytes = cryptoService.decryptWithRSA(encryptedSessionKey, keyManager.getNodePrivateKey());
        SecretKey remoteSessionKey = keyManager.createSecretKey(sessionKeyBytes);
        
        // Complete the exchange
        session.setState(ExchangeState.COMPLETED);
        session.updateTimestamp();
        
        // Store the session key (use the key we generated)
        keyManager.storeSessionKey(senderNodeId, session.getSessionKey());
        
        System.out.println("[Key Exchange] Key exchange completed with " + senderNodeId);
        
        // Clean up the session
        activeSessions.remove(senderNodeId);
        
        return null; // no reply needed
    }
    
    /**
     * Check whether the key exchange has completed
     */
    public boolean isKeyExchangeCompleted(String nodeId) {
        return keyManager.getSessionKey(nodeId) != null;
    }
    
    /**
     * Clean up timed-out sessions
     */
    public void cleanupTimeoutSessions() {
        long currentTime = System.currentTimeMillis();
        activeSessions.entrySet().removeIf(entry -> {
            ExchangeSession session = entry.getValue();
            if (currentTime - session.getTimestamp() > SESSION_TIMEOUT) {
                System.out.println("[Key Exchange] Cleaning up timed-out session: " + entry.getKey());
                return true;
            }
            return false;
        });
    }
    
    /**
     * Get the number of active sessions
     */
    public int getActiveSessionCount() {
        return activeSessions.size();
    }
    
    /**
     * Force-complete a key exchange (for testing)
     */
    public void forceCompleteExchange(String nodeId) {
        ExchangeSession session = activeSessions.get(nodeId);
        if (session != null) {
            session.setState(ExchangeState.COMPLETED);
            activeSessions.remove(nodeId);
        }
    }
}
