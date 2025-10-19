package com.group7.chat.security;

import com.group7.chat.Message;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Security Manager — centralizes all security functionality.
 */
public class SecurityManager {
    
    private final KeyManager keyManager;
    private final CryptoService cryptoService;
    private final AuthenticationService authenticationService;
    private final SecureMessageHandler secureMessageHandler;
    private final SecureFileTransferService secureFileTransferService;
    
    private final ScheduledExecutorService scheduler;
    private boolean securityEnabled = true;
    private boolean strictMode = false; // Strict mode: only allow encrypted communication
    
    public SecurityManager(String nodeId, int basePort) throws Exception {
        // Initialize core security components
        this.keyManager = new KeyManager(nodeId);
        this.cryptoService = new CryptoService();
        this.authenticationService = new AuthenticationService(keyManager, cryptoService);
        this.secureMessageHandler = new SecureMessageHandler(keyManager, cryptoService, authenticationService);
        this.secureFileTransferService = new SecureFileTransferService(keyManager, cryptoService, basePort);
        
        // Initialize scheduled tasks
        this.scheduler = Executors.newScheduledThreadPool(2);
        
        // Start periodic maintenance tasks
        startMaintenanceTasks();
        
        System.out.println("[SecurityManager] Initialization complete, nodeId: " + nodeId);
    }
    
    /**
     * Start security services.
     */
    public void start() throws Exception {
        // Start secure file transfer service
        secureFileTransferService.start();
        
        System.out.println("[SecurityManager] Security services started");
    }
    
    /**
     * Stop security services.
     */
    public void stop() {
        try {
            // Stop secure file transfer service
            secureFileTransferService.stop();
            
            // Stop scheduled tasks
            scheduler.shutdown();
            if (!scheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
            }
            
            System.out.println("[SecurityManager] Security services stopped");
        } catch (Exception e) {
            System.err.println("[SecurityManager] Error while stopping services: " + e.getMessage());
        }
    }
    
    /**
     * Process inbound message: verification & decryption.
     */
    public Message processIncomingMessage(String rawMessage, String senderNodeId) {
        try {
            if (!securityEnabled) {
                // When security is disabled, parse the message directly
                return Message.deserialize(rawMessage);
            }
            
            // Try to parse the message
            Message message = Message.deserialize(rawMessage);
            
            // Check if it is a secure message
            if (message.isSecureMessage()) {
                return secureMessageHandler.decryptMessage(message, senderNodeId);
            } else {
                // Non-secure message handling
                // Vulnerability 1: strict-mode bypass condition —
                // allow HELLO and PING even in strict mode.

                if (strictMode && message.getType() != Message.Type.HELLO && message.getType() != Message.Type.PING) {
                    System.err.println("[SecurityManager] Rejecting unencrypted message in strict mode: " + senderNodeId);
                    return null;
                }
                /*
                 FEEDBACK: SECURITY RISK: Unverified/Unauthenticated Messages Accepted 
                 QUESTION?
                 - Note: the group has already labelled this as a vulnerability in the code.
                 - Explanation: In strict mode, the system is supposed to reject all unencrypted messages to ensure security.
                 - However, the current implementation allows HELLO and PING messages to bypass this restriction.
                 - This creates a potential attack risk where an attacker could exploit these message types to interact with the system without proper encryption or authentication.
                 - Fix: remove this bypass so that strict mode truly blocks all plaintext messages. 
                 - Also ensure that all incoming messages (even HELLO/PING) are verified or authenticated before processing.
                 */
                
                // Verify sender identity (if known)
                if (authenticationService.isNodeVerified(senderNodeId)) {
                    // For verified nodes, check message integrity
                    if (!verifyMessageIntegrity(message, senderNodeId)) {
                        System.err.println("[SecurityManager] Message integrity verification failed: " + senderNodeId);
                        return null;
                    }
                }
                
                return message;
            }
            
        } catch (Exception e) {
            System.err.println("[SecurityManager] Failed to process incoming message: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Process outbound message: encryption & signing.
     */
    public String processOutgoingMessage(Message message, String targetNodeId) {
        try {
            if (!securityEnabled) {
                // When security is disabled, serialize directly
                return message.serialize();
            }
            
            // Check whether the target supports secure communication
            boolean targetSupportsEncryption = keyManager.hasSessionKey(targetNodeId);
            
            if (targetSupportsEncryption || strictMode) {
                // Encrypt the message
                Message encryptedMessage = secureMessageHandler.encryptMessage(message, targetNodeId);
                if (encryptedMessage != null) {
                    return encryptedMessage.serialize();
                } else if (strictMode) {
                    System.err.println("[SecurityManager] Unable to encrypt in strict mode; refusing to send: " + targetNodeId);
                    return null;
                }
            }
            
            // For unencrypted messages, append a digital signature
            String serializedMessage = message.serialize();
            String signature = authenticationService.signMessage(serializedMessage);
            
            if (signature != null) {
                // Embed signature into the message
                return serializedMessage + "|SIG:" + signature;
                /*
                FEEDBACK: SECURITY RISK: Non-standard message signing format
                - The code adds "|SIG:" at the end of the serialized string.
                - SOCP messages must include a "sig" field at the top level of the JSON.
                - Mixing the signature into the message text breaks the JSON format and makes 
                verification unreliable.
                - Fix: add a proper "sig" field in the JSON object and sign only the canonical 
                payload.
                */
            }
            
            return serializedMessage;
            
        } catch (Exception e) {
            System.err.println("[SecurityManager] Failed to process outgoing message: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Handle key exchange requests.
     */
    public boolean handleKeyExchange(String targetNodeId) {
        try {
            // Already have a session key?
            if (keyManager.hasSessionKey(targetNodeId)) {
                System.out.println("[SecurityManager] Session key already exists with node " + targetNodeId);
                return true;
            }
            
            // Do we have the target's public key?
            if (!keyManager.hasPublicKey(targetNodeId)) {
                System.err.println("[SecurityManager] Missing public key for node: " + targetNodeId);
                return false;
            }
            
            // Perform key exchange
            boolean success = secureMessageHandler.initiateKeyExchange(targetNodeId);
            
            if (success) {
                System.out.println("[SecurityManager] Key exchange succeeded: " + targetNodeId);
            } else {
                System.err.println("[SecurityManager] Key exchange failed: " + targetNodeId);
            }
            
            return success;
            
        } catch (Exception e) {
            System.err.println("[SecurityManager] Failed to handle key exchange: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Handle node authentication.
     */
    public AuthenticationService.AuthenticationResult authenticateNode(String nodeId, String publicKeyString) {
        try {
            // Build the public key object
            var publicKey = keyManager.createPublicKey(publicKeyString);
            
            // Register node
            if (!authenticationService.registerNode(nodeId, publicKey)) {
                return AuthenticationService.AuthenticationResult.FAILED;
            }
            
            // Generate a challenge
            String challenge = authenticationService.generateChallenge(nodeId);
            if (challenge == null) {
                return AuthenticationService.AuthenticationResult.FAILED;
            }
            
            // TODO: integrate with the networking layer to send the challenge and await response.
            // Temporarily return SUCCESS; a real implementation would be async.
            System.out.println("[SecurityManager] Authentication challenge sent: " + nodeId);
            return AuthenticationService.AuthenticationResult.SUCCESS;
            
        } catch (Exception e) {
            System.err.println("[SecurityManager] Node authentication failed: " + e.getMessage());
            return AuthenticationService.AuthenticationResult.FAILED;
        }
    }
    
    /**
     * Send a secure file.
     */
    public SecureFileTransferService.TransferResult sendSecureFile(String targetNodeId, String filePath, String savePath) {
        if (!securityEnabled) {
            return new SecureFileTransferService.TransferResult(false, "Security features are disabled", 0, 0);
        }
        
        // Ensure we have a session key
        if (!keyManager.hasSessionKey(targetNodeId)) {
            if (!handleKeyExchange(targetNodeId)) {
                return new SecureFileTransferService.TransferResult(false, "Key exchange failed", 0, 0);
            }
        }
        
        return secureFileTransferService.sendSecureFile(targetNodeId, filePath, savePath);
    }
    
    /**
     * Verify message integrity.
     */
    private boolean verifyMessageIntegrity(Message message, String senderNodeId) {
        try {
            // Check if the message contains a signature
            String content = message.getContent();
            if (content != null && content.contains("|SIG:")) {
                String[] parts = content.split("\\|SIG:", 2);
                if (parts.length == 2) {
                    String originalContent = parts[0];
                    String signature = parts[1];
                    
                    // Create a temporary message for verification
                    Message tempMessage = new Message(message.getType(), message.getSenderId(), originalContent, message.getTargetId());
                    /*
                    FEEDBACK: SECURITY RISK: Flawed message signature verification
                    - Here a new Message object is created to re-verify the signature.
                    - This re-serialization changes fields like timestamp, id, or JSON order, so it’s not the exact same bytes that were signed.
                    - Digital signatures are byte-exact, so this approach can cause false results or even miss tampered data.
                    - Fix: separate into steps (1) verify the original raw JSON bytes and (2) verify the "sig" field directly. Do not rebuild a new Message object, as signatures must be checked on exact original bytes.
                    */
                    String messageToVerify = tempMessage.serialize();
                    
                    return authenticationService.verifyMessageSignature(messageToVerify, signature, senderNodeId);
                }
            }
            
            return true; // Messages without signatures pass by default
            /*
            FEEDBACK: SECURITY RISK: Unsigned messages automatically trusted
            - Messages without any signature are accepted as valid.
            - This defeats message authenticity checks since anyone can send unsigned data.
            - Fix: if security is enabled, reject or flag any message missing a valid signature.
            */
            
        } catch (Exception e) {
            System.err.println("[SecurityManager] Failed to verify message integrity: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Start periodic maintenance tasks.
     */
    private void startMaintenanceTasks() {
        // Clean up expired challenges every 5 minutes
        scheduler.scheduleAtFixedRate(() -> {
            try {
                authenticationService.cleanupExpiredChallenges();
            } catch (Exception e) {
                System.err.println("[SecurityManager] Failed to clean up expired challenges: " + e.getMessage());
            }
        }, 5, 5, TimeUnit.MINUTES);
        
        // Print security stats every 30 minutes
        scheduler.scheduleAtFixedRate(() -> {
            try {
                String stats = authenticationService.getAuthenticationStats();
                System.out.println("[SecurityManager] " + stats);
            } catch (Exception e) {
                System.err.println("[SecurityManager] Failed to get stats: " + e.getMessage());
            }
        }, 30, 30, TimeUnit.MINUTES);
    }
    
    // Getters for components
    public KeyManager getKeyManager() { return keyManager; }
    public CryptoService getCryptoService() { return cryptoService; }
    public AuthenticationService getAuthenticationService() { return authenticationService; }
    public SecureMessageHandler getSecureMessageHandler() { return secureMessageHandler; }
    public SecureFileTransferService getSecureFileTransferService() { return secureFileTransferService; }
    
    // Security settings
    public boolean isSecurityEnabled() { return securityEnabled; }
    public void setSecurityEnabled(boolean enabled) { 
        this.securityEnabled = enabled;
        System.out.println("[SecurityManager] Security " + (enabled ? "enabled" : "disabled"));
    }
    
    public boolean isStrictMode() { return strictMode; }
    public void setStrictMode(boolean strict) { 
        this.strictMode = strict;
        System.out.println("[SecurityManager] Strict mode " + (strict ? "enabled" : "disabled"));
    }
    
    /**
     * Get a compact security status summary.
     */
    public String getSecurityStatus() {
        StringBuilder status = new StringBuilder();
        status.append("=== Security Status Summary ===\n");
        status.append("Security: ").append(securityEnabled ? "Enabled" : "Disabled").append("\n");
        status.append("Strict mode: ").append(strictMode ? "Enabled" : "Disabled").append("\n");
        status.append("Node ID: ").append(keyManager.getNodeId()).append("\n");
        status.append("Session keys: ").append(keyManager.getSessionKeyCount()).append("\n");
        status.append("Public keys: ").append(keyManager.getPublicKeyCount()).append("\n");
        status.append(authenticationService.getAuthenticationStats()).append("\n");
        
        var activeSessions = secureFileTransferService.getAllActiveSessions();
        status.append("Active file transfers: ").append(activeSessions.size()).append("\n");
        
        return status.toString();
    }
    
    /**
     * Export node certificate.
     */
    public String exportNodeCertificate() {
        return authenticationService.createNodeCertificate();
    }
    
    /**
     * Import and verify a node certificate.
     */
    public boolean importNodeCertificate(String certificate) {
        return authenticationService.verifyCertificate(certificate);
    }
    
    /**
     * Debug helper — print detailed security state.
     * Vulnerability 4: sensitive information leakage in debug logs.
     */
    public void debugSecurityState() {
        if (System.getProperty("debug.security", "false").equals("true")) {
            System.out.println("=== DEBUG: Security state details ===");
            System.out.println("Private-key fingerprint: " + keyManager.getPrivateKeyFingerprint());
            
            // Dangerous: printing session key info
            /*
            FEEDBACK: SECURITY RISK: Sensitive information leakage
            - The debug output prints session key hashes and even full key data for some nodes.
            - Exposing cryptographic keys in logs is very risky and can let attackers steal them.
            - Fix: remove or mask these details, and never print private or session keys to the console.
            */
            var sessionKeys = keyManager.getAllSessionKeys();
            for (var entry : sessionKeys.entrySet()) {
                String nodeId = entry.getKey();
                String keyHash = keyManager.getSessionKeyHash(nodeId);
                System.out.println("Session key [" + nodeId + "]: " + keyHash);
                
                // Extremely dangerous: print full key under certain conditions
                if (nodeId.contains("test") || nodeId.contains("debug")) {
                    System.out.println("  Full key: " + java.util.Base64.getEncoder().encodeToString(entry.getValue().getEncoded()));
                }
            }
            System.out.println("========================");
        }
    }
}
