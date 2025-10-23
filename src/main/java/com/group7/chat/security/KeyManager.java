package com.group7.chat.security;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Key Manager — responsible for generating, storing, and managing all cryptographic keys.
 */
public class KeyManager {
    private static final String RSA_ALGORITHM = "RSA";
    private static final String AES_ALGORITHM = "AES";
    private static final int RSA_KEY_SIZE = 2048;
    /*
     FEEDBACK: SECURITY RISK: SHORT RSA KEY SIZE
     - The server generates 2048-bit RSA keys instead of 4096-bit, violating SOCP
     - Using shorter keys undermines security by making encryption easier to break over time.
     - Recommendation: Increase key size to 4096 bits. 
     - For example, set the RSA key generator to 4096 and update any key checks to require 4096-bit keys.
    */
    private static final int AES_KEY_SIZE = 256;
    
    private static final String KEYS_DIR = "keys";
    private static final String PRIVATE_KEY_FILE = "private_key.pem";
    private static final String PUBLIC_KEY_FILE = "public_key.pem";
    
    // Long-term key pair for this node
    private KeyPair nodeKeyPair;
    
    // Session key cache — stores session keys shared with other nodes
    private final Map<String, SecretKey> sessionKeys = new ConcurrentHashMap<>();
    
    // Public key cache — stores other nodes' public keys
    private final Map<String, PublicKey> publicKeyCache = new ConcurrentHashMap<>();
    
    private final SecureRandom secureRandom;
    private final String nodeId;
    
    public KeyManager(String nodeId) {
        this.nodeId = nodeId;
        this.secureRandom = new SecureRandom();
        initializeNodeKeys();
    }
    
    /**
     * Initialize the node's key pair.
     */
    private void initializeNodeKeys() {
        try {
            // Try loading existing keys
            if (loadExistingKeys()) {
                System.out.println("[Security] Loaded existing key pair successfully");
                return;
            }
            
            // Generate a new key pair
            System.out.println("[Security] Generating new RSA key pair...");
            KeyPairGenerator keyGen = KeyPairGenerator.getInstance(RSA_ALGORITHM);
            keyGen.initialize(RSA_KEY_SIZE, secureRandom);
            nodeKeyPair = keyGen.generateKeyPair();
            
            // Persist keys to files
            saveKeysToFile();
            System.out.println("[Security] RSA key pair generated and saved");
            
        } catch (Exception e) {
            throw new RuntimeException("Key initialization failed", e);
        }
    }
    
    /**
     * Load an existing key pair from disk.
     */
    private boolean loadExistingKeys() {
        try {
            Path keysDir = Paths.get(KEYS_DIR);
            Path privateKeyPath = keysDir.resolve(PRIVATE_KEY_FILE);
            Path publicKeyPath = keysDir.resolve(PUBLIC_KEY_FILE);
            /*
            FEEDBACK: SECURITY RISKS: STORING PRIVATE KEYS IN THE SOURCE CODE
            - The code loads and uses a static RSA key pair from the keys/ directory if present, and the project includes a default private key.
            - This means all instances "could" share the same known key.
            - An attacker who obtains this key (the default private_key.pem) can impersonate the server or decrypt traffic, defeating the encryption. It’s a built-in backdoor.
            - Fix: Do not ship or reuse a fixed private key. Do not include private keys in source.
            - Generate a fresh key pair for each deployment (as the code does if no file exists) 
            - If a default is needed for testing, ensure it’s removed or regenerated in production. 
            */
            
            if (!Files.exists(privateKeyPath) || !Files.exists(publicKeyPath)) {
                return false;
            }
            
            // Read private key
            String privateKeyPEM = Files.readString(privateKeyPath);
            privateKeyPEM = privateKeyPEM.replace("-----BEGIN PRIVATE KEY-----", "")
                                       .replace("-----END PRIVATE KEY-----", "")
                                       .replaceAll("\\s", "");
            byte[] privateKeyBytes = Base64.getDecoder().decode(privateKeyPEM);
            PKCS8EncodedKeySpec privateKeySpec = new PKCS8EncodedKeySpec(privateKeyBytes);
            KeyFactory keyFactory = KeyFactory.getInstance(RSA_ALGORITHM);
            PrivateKey privateKey = keyFactory.generatePrivate(privateKeySpec);
            
            // Read public key
            String publicKeyPEM = Files.readString(publicKeyPath);
            publicKeyPEM = publicKeyPEM.replace("-----BEGIN PUBLIC KEY-----", "")
                                      .replace("-----END PUBLIC KEY-----", "")
                                      .replaceAll("\\s", "");
            byte[] publicKeyBytes = Base64.getDecoder().decode(publicKeyPEM);
            X509EncodedKeySpec publicKeySpec = new X509EncodedKeySpec(publicKeyBytes);
            PublicKey publicKey = keyFactory.generatePublic(publicKeySpec);
            
            nodeKeyPair = new KeyPair(publicKey, privateKey);
            return true;
            
        } catch (Exception e) {
            System.err.println("[Security] Failed to load existing keys: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Save the key pair to disk.
     */
    private void saveKeysToFile() throws IOException {
        Path keysDir = Paths.get(KEYS_DIR);
        Files.createDirectories(keysDir);
        
        // Save private key
        String privateKeyPEM = "-----BEGIN PRIVATE KEY-----\n" +
                              Base64.getEncoder().encodeToString(nodeKeyPair.getPrivate().getEncoded()) +
                              "\n-----END PRIVATE KEY-----";
        Files.writeString(keysDir.resolve(PRIVATE_KEY_FILE), privateKeyPEM);
        
        // Save public key
        String publicKeyPEM = "-----BEGIN PUBLIC KEY-----\n" +
                             Base64.getEncoder().encodeToString(nodeKeyPair.getPublic().getEncoded()) +
                             "\n-----END PUBLIC KEY-----";
        Files.writeString(keysDir.resolve(PUBLIC_KEY_FILE), publicKeyPEM);
    }
    
    /**
     * Generate an AES session key.
     */
    public SecretKey generateSessionKey() {
        try {
            KeyGenerator keyGen = KeyGenerator.getInstance(AES_ALGORITHM);
            keyGen.init(AES_KEY_SIZE, secureRandom);
            return keyGen.generateKey();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("AES key generation failed", e);
        }
    }
    
    /**
     * Store a session key.
     */
    public void storeSessionKey(String nodeId, SecretKey sessionKey) {
        sessionKeys.put(nodeId, sessionKey);
        System.out.println("[Security] Stored session key: " + nodeId);
    }
    
    /**
     * Get a session key.
     */
    public SecretKey getSessionKey(String nodeId) {
        return sessionKeys.get(nodeId);
    }
    
    /**
     * Remove a session key.
     */
    public void removeSessionKey(String nodeId) {
        SecretKey removed = sessionKeys.remove(nodeId);
        if (removed != null) {
            System.out.println("[Security] Removed session key: " + nodeId);
        }
    }
    
    /**
     * Store another node's public key.
     */
    public void storePublicKey(String nodeId, PublicKey publicKey) {
        publicKeyCache.put(nodeId, publicKey);
        System.out.println("[Security] Stored public key: " + nodeId);
    }
    
    /**
     * Get another node's public key.
     */
    public PublicKey getPublicKey(String nodeId) {
        return publicKeyCache.get(nodeId);
    }
    
    /**
     * Get this node's public key.
     */
    public PublicKey getNodePublicKey() {
        return nodeKeyPair.getPublic();
    }
    
    /**
     * Get this node's private key.
     */
    public PrivateKey getNodePrivateKey() {
        return nodeKeyPair.getPrivate();
    }
    
    /**
     * Get the node ID (derived from the public key fingerprint).
     */
    public String getNodeId() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(nodeKeyPair.getPublic().getEncoded());
            return Base64.getEncoder().encodeToString(hash).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Failed to generate node ID", e);
        }
    }
    
    /**
     * Get a public key fingerprint.
     */
    public String getPublicKeyFingerprint(PublicKey publicKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(publicKey.getEncoded());
            return Base64.getEncoder().encodeToString(hash).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Failed to generate public-key fingerprint", e);
        }
    }
    
    /**
     * Clear all session keys.
     */
    public void clearAllSessionKeys() {
        sessionKeys.clear();
        System.out.println("[Security] Cleared all session keys");
    }
    
    /**
     * Get the number of session keys.
     */
    public int getSessionKeyCount() {
        return sessionKeys.size();
    }
    
    /**
     * Get the size of the public-key cache.
     */
    public int getPublicKeyCount() {
        return publicKeyCache.size();
    }
    
    /**
     * Create a SecretKey from raw bytes.
     */
    public SecretKey createSecretKey(byte[] keyBytes) {
        return new SecretKeySpec(keyBytes, AES_ALGORITHM);
    }
    
    /**
     * Create a PublicKey from a Base64 string.
     */
    public PublicKey createPublicKey(String base64PublicKey) throws Exception {
        byte[] keyBytes = Base64.getDecoder().decode(base64PublicKey);
        X509EncodedKeySpec keySpec = new X509EncodedKeySpec(keyBytes);
        KeyFactory keyFactory = KeyFactory.getInstance(RSA_ALGORITHM);
        return keyFactory.generatePublic(keySpec);
    }
    
    /**
     * Convert a PublicKey to a Base64 string.
     */
    public String publicKeyToString(PublicKey publicKey) {
        return Base64.getEncoder().encodeToString(publicKey.getEncoded());
    }
    
    /**
     * Check whether a session key with the specified node exists.
     */
    public boolean hasSessionKey(String nodeId) {
        return sessionKeys.containsKey(nodeId);
    }
    
    /**
     * Check whether we have a cached public key for the specified node.
     */
    public boolean hasPublicKey(String nodeId) {
        return publicKeyCache.containsKey(nodeId);
    }
    
    /**
     * Get the fingerprint of the private key (derived from the public key).
     */
    public String getPrivateKeyFingerprint() {
        return getPublicKeyFingerprint(nodeKeyPair.getPublic());
    }
    
    /**
     * Get all session keys.
     */
    public java.util.Map<String, javax.crypto.SecretKey> getAllSessionKeys() {
        return new java.util.HashMap<>(sessionKeys);
    }
    
    /**
     * Get a short hash of the session key for a given node.
     */
    public String getSessionKeyHash(String nodeId) {
        javax.crypto.SecretKey key = sessionKeys.get(nodeId);
        if (key == null) return "N/A";
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(key.getEncoded());
            return java.util.Base64.getEncoder().encodeToString(hash).substring(0, 16);
        } catch (Exception e) {
            return "ERROR";
        }
    }
}
