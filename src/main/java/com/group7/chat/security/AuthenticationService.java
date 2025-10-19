package com.group7.chat.security;

import java.security.PublicKey;
import java.security.PrivateKey;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Authentication service — handles node authentication and digital signatures.
 */
public class AuthenticationService {
    
    private final KeyManager keyManager;
    private final CryptoService cryptoService;
    
    // Trusted nodes map
    private final Map<String, TrustedNode> trustedNodes = new ConcurrentHashMap<>();
    
    // Challenge–response cache (prevents replay attacks)
    private final Map<String, ChallengeData> activeChallenges = new ConcurrentHashMap<>();
    
    // Challenge timeout (5 minutes)
    private static final long CHALLENGE_TIMEOUT = 300000;
    
    /**
     * Trusted node information
     */
    public static class TrustedNode {
        private final String nodeId;
        private final PublicKey publicKey;
        private final String fingerprint;
        private final long firstSeen;
        private long lastSeen;
        private boolean verified;
        private int trustLevel; // 0–100, trust level
        
        public TrustedNode(String nodeId, PublicKey publicKey, String fingerprint) {
            this.nodeId = nodeId;
            this.publicKey = publicKey;
            this.fingerprint = fingerprint;
            this.firstSeen = System.currentTimeMillis();
            this.lastSeen = firstSeen;
            this.verified = false;
            this.trustLevel = 0;
        }
        
        // Getters and setters
        public String getNodeId() { return nodeId; }
        public PublicKey getPublicKey() { return publicKey; }
        public String getFingerprint() { return fingerprint; }
        public long getFirstSeen() { return firstSeen; }
        public long getLastSeen() { return lastSeen; }
        public boolean isVerified() { return verified; }
        public int getTrustLevel() { return trustLevel; }
        
        public void updateLastSeen() { this.lastSeen = System.currentTimeMillis(); }
        public void setVerified(boolean verified) { this.verified = verified; }
        public void setTrustLevel(int trustLevel) { 
            this.trustLevel = Math.max(0, Math.min(100, trustLevel)); 
        }
        
        public void increaseTrust(int amount) {
            setTrustLevel(trustLevel + amount);
        }
        
        public void decreaseTrust(int amount) {
            setTrustLevel(trustLevel - amount);
        }
    }
    
    /**
     * Challenge data
     */
    private static class ChallengeData {
        private final String challenge;
        private final long timestamp;
        private final String nodeId;
        
        public ChallengeData(String challenge, String nodeId) {
            this.challenge = challenge;
            this.nodeId = nodeId;
            this.timestamp = System.currentTimeMillis();
        }
        
        public String getChallenge() { return challenge; }
        public long getTimestamp() { return timestamp; }
        public String getNodeId() { return nodeId; }
        
        public boolean isExpired() {
            return System.currentTimeMillis() - timestamp > CHALLENGE_TIMEOUT;
        }
    }
    
    /**
     * Authentication result
     */
    public enum AuthenticationResult {
        SUCCESS,            // Verified successfully
        FAILED,             // Verification failed
        INVALID_SIGNATURE,  // Invalid signature
        EXPIRED_CHALLENGE,  // Challenge expired
        UNKNOWN_NODE,       // Unknown node
        TRUST_INSUFFICIENT  // Insufficient trust level
    }
    
    public AuthenticationService(KeyManager keyManager, CryptoService cryptoService) {
        this.keyManager = keyManager;
        this.cryptoService = cryptoService;
    }
    
    /**
     * Register a new node
     */
    public boolean registerNode(String nodeId, PublicKey publicKey) {
        try {
            // Verify node ID matches the public key
            String expectedNodeId = keyManager.getPublicKeyFingerprint(publicKey);
            if (!expectedNodeId.equals(nodeId)) {
                System.err.println("[Auth] Node ID does not match public key: " + nodeId);
                return false;
            }
            
            // Check key strength
            if (!cryptoService.isKeyStrengthSufficient(publicKey)) {
                System.err.println("[Auth] Public key strength insufficient: " + nodeId);
                return false;
            }
            
            String fingerprint = keyManager.getPublicKeyFingerprint(publicKey);
            TrustedNode trustedNode = new TrustedNode(nodeId, publicKey, fingerprint);
            trustedNodes.put(nodeId, trustedNode);
            
            // Store the public key in the key manager
            keyManager.storePublicKey(nodeId, publicKey);
            
            System.out.println("[Auth] Registered new node: " + nodeId + " (fingerprint: " + fingerprint + ")");
            return true;
            
        } catch (Exception e) {
            System.err.println("[Auth] Failed to register node: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Generate an authentication challenge
     */
    public String generateChallenge(String targetNodeId) {
        try {
            // Generate a random challenge string
            byte[] challengeBytes = cryptoService.generateRandomBytes(32);
            String challenge = Base64.getEncoder().encodeToString(challengeBytes);
            
            // Store the challenge data
            activeChallenges.put(challenge, new ChallengeData(challenge, targetNodeId));
            
            System.out.println("[Auth] Generated challenge for node: " + targetNodeId);
            return challenge;
            
        } catch (Exception e) {
            System.err.println("[Auth] Failed to generate challenge: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Respond to an authentication challenge
     */
    public String respondToChallenge(String challenge) {
        try {
            // Sign the challenge with the private key
            byte[] challengeBytes = challenge.getBytes();
            byte[] signature = cryptoService.sign(challengeBytes, keyManager.getNodePrivateKey());
            
            // Create response (includes signature and node info)
            String nodeId = keyManager.getNodeId();
            String publicKeyString = keyManager.publicKeyToString(keyManager.getNodePublicKey());
            String signatureString = Base64.getEncoder().encodeToString(signature);
            
            String response = String.join(":", nodeId, publicKeyString, signatureString);
            
            System.out.println("[Auth] Responding to challenge: " + challenge.substring(0, 8) + "...");
            return response;
            
        } catch (Exception e) {
            System.err.println("[Auth] Failed to respond to challenge: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Verify a challenge response
     */
    public AuthenticationResult verifyResponse(String challenge, String response) {
        try {
            // Check that the challenge exists and hasn't expired
            ChallengeData challengeData = activeChallenges.get(challenge);
            if (challengeData == null) {
                return AuthenticationResult.EXPIRED_CHALLENGE;
            }
            
            if (challengeData.isExpired()) {
                activeChallenges.remove(challenge);
                return AuthenticationResult.EXPIRED_CHALLENGE;
            }
            
            // Parse the response
            String[] parts = response.split(":", 3);
            if (parts.length != 3) {
                return AuthenticationResult.FAILED;
            }
            
            String nodeId = parts[0];
            String publicKeyString = parts[1];
            String signatureString = parts[2];
            
            // Verify the node is registered
            TrustedNode trustedNode = trustedNodes.get(nodeId);
            if (trustedNode == null) {
                // Try to register the new node
                try {
                    PublicKey publicKey = keyManager.createPublicKey(publicKeyString);
                    if (!registerNode(nodeId, publicKey)) {
                        return AuthenticationResult.UNKNOWN_NODE;
                    }
                    trustedNode = trustedNodes.get(nodeId);
                } catch (Exception e) {
                    return AuthenticationResult.UNKNOWN_NODE;
                }
            }
            
            // Verify the signature
            byte[] challengeBytes = challenge.getBytes();
            byte[] signature = Base64.getDecoder().decode(signatureString);
            
            boolean signatureValid = cryptoService.verifySignature(
                challengeBytes, signature, trustedNode.getPublicKey());
            
            if (!signatureValid) {
                trustedNode.decreaseTrust(10);
                return AuthenticationResult.INVALID_SIGNATURE;
            }
            
            // Success: update node information
            trustedNode.setVerified(true);
            trustedNode.updateLastSeen();
            trustedNode.increaseTrust(5);
            
            // Clean up the challenge
            activeChallenges.remove(challenge);
            
            System.out.println("[Auth] Verification succeeded: " + nodeId + " (trust level: " + trustedNode.getTrustLevel() + ")");
            return AuthenticationResult.SUCCESS;
            
        } catch (Exception e) {
            System.err.println("[Auth] Failed to verify response: " + e.getMessage());
            return AuthenticationResult.FAILED;
        }
    }
    
    /**
     * Sign a message
     */
    public String signMessage(String message) {
        try {
            byte[] messageBytes = message.getBytes();
            byte[] signature = cryptoService.sign(messageBytes, keyManager.getNodePrivateKey());
            return Base64.getEncoder().encodeToString(signature);
        } catch (Exception e) {
            System.err.println("[Auth] Failed to sign message: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Verify a message signature
     */
    public boolean verifyMessageSignature(String message, String signature, String senderNodeId) {
        try {
            TrustedNode trustedNode = trustedNodes.get(senderNodeId);
            if (trustedNode == null) {
                System.err.println("[Auth] Unknown sender: " + senderNodeId);
                return false;
            }
            
            byte[] messageBytes = message.getBytes();
            byte[] signatureBytes = Base64.getDecoder().decode(signature);
            
            boolean valid = cryptoService.verifySignature(
                messageBytes, signatureBytes, trustedNode.getPublicKey());
            
            if (valid) {
                trustedNode.updateLastSeen();
                trustedNode.increaseTrust(1);
            } else {
                trustedNode.decreaseTrust(5);
            }
            
            return valid;
            
        } catch (Exception e) {
            System.err.println("[Auth] Failed to verify message signature: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Check if a node is trusted
     */
    public boolean isNodeTrusted(String nodeId) {
        TrustedNode node = trustedNodes.get(nodeId);
        return node != null && node.isVerified() && node.getTrustLevel() >= 50;
    }
    
    /**
     * Check if a node is verified
     */
    public boolean isNodeVerified(String nodeId) {
        TrustedNode node = trustedNodes.get(nodeId);
        return node != null && node.isVerified();
    }
    
    /**
     * Get a node’s trust level
     */
    public int getNodeTrustLevel(String nodeId) {
        TrustedNode node = trustedNodes.get(nodeId);
        return node != null ? node.getTrustLevel() : 0;
    }
    
    /**
     * Get trusted-node info
     */
    public TrustedNode getTrustedNode(String nodeId) {
        return trustedNodes.get(nodeId);
    }
    
    /**
     * Get all trusted nodes
     */
    public Map<String, TrustedNode> getAllTrustedNodes() {
        return new ConcurrentHashMap<>(trustedNodes);
    }
    
    /**
     * Remove a node
     */
    public boolean removeNode(String nodeId) {
        TrustedNode removed = trustedNodes.remove(nodeId);
        if (removed != null) {
            System.out.println("[Auth] Removed node: " + nodeId);
            return true;
        }
        return false;
    }
    
    /**
     * Manually set a node’s trust level
     */
    public boolean setNodeTrustLevel(String nodeId, int trustLevel) {
        TrustedNode node = trustedNodes.get(nodeId);
        if (node != null) {
            node.setTrustLevel(trustLevel);
            System.out.println("[Auth] Set node trust level: " + nodeId + " -> " + trustLevel);
            return true;
        }
        return false;
    }
    
    /**
     * Clean up expired challenges
     */
    public void cleanupExpiredChallenges() {
        activeChallenges.entrySet().removeIf(entry -> {
            if (entry.getValue().isExpired()) {
                System.out.println("[Auth] Cleaning expired challenge: " + entry.getKey().substring(0, 8) + "...");
                return true;
            }
            return false;
        });
    }
    
    /**
     * Get authentication statistics
     */
    public String getAuthenticationStats() {
        int totalNodes = trustedNodes.size();
        int verifiedNodes = (int) trustedNodes.values().stream().filter(TrustedNode::isVerified).count();
        int trustedNodesCount = (int) this.trustedNodes.values().stream().filter(node -> node.getTrustLevel() >= 50).count();
        int activeChallenges = this.activeChallenges.size();
        
        return String.format("Node stats: total=%d, verified=%d, trusted=%d, active challenges=%d", 
            totalNodes, verifiedNodes, trustedNodesCount, activeChallenges);
    }
    
    /**
     * Create a node certificate (simplified)
     */
    public String createNodeCertificate() {
        try {
            String nodeId = keyManager.getNodeId();
            String publicKeyString = keyManager.publicKeyToString(keyManager.getNodePublicKey());
            long timestamp = System.currentTimeMillis();
            
            String certificateData = String.join(":", nodeId, publicKeyString, String.valueOf(timestamp));
            String signature = signMessage(certificateData);
            
            return certificateData + ":" + signature;
            
        } catch (Exception e) {
            System.err.println("[Auth] Failed to create node certificate: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Verify a node certificate
     */
    public boolean verifyCertificate(String certificate) {
        try {
            String[] parts = certificate.split(":", 4);
            if (parts.length != 4) {
                return false;
            }
            
            String nodeId = parts[0];
            String publicKeyString = parts[1];
            String timestamp = parts[2];
            String signature = parts[3];
            
            String certificateData = String.join(":", nodeId, publicKeyString, timestamp);
            
            // Validate timestamp (certificate valid for 1 year)
            long certTime = Long.parseLong(timestamp);
            long currentTime = System.currentTimeMillis();
            if (currentTime - certTime > 365L * 24 * 60 * 60 * 1000) {
                return false; // Certificate expired
            }
            
            return verifyMessageSignature(certificateData, signature, nodeId);
            
        } catch (Exception e) {
            System.err.println("[Auth] Failed to verify certificate: " + e.getMessage());
            return false;
        }
    }
}
