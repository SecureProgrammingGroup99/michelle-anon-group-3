package com.group7.chat.security;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Base64;

/**
 * Cryptography service — provides RSA and AES encrypt/decrypt utilities.
 */
public class CryptoService {
    private static final String RSA_TRANSFORMATION = "RSA/ECB/OAEPWITHSHA-256ANDMGF1PADDING";
    private static final String AES_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String SIGNATURE_ALGORITHM = "SHA256withRSA";
    /*
     * FEEDBACK: SECURITY RISKS: Non-compliant Signature Algorithm
     - The group seems to be using "SHA256withRSA" for digital signatures.
     - SOCP requires the use of RSASSA-PSS with SHA-256 for RSA signatures to enhance security.
     - "SHA256withRSA" is the old PKCS#1 v1.5 scheme, which is less secure than RSASSA-PSS.
     - Using an older signature scheme is a compliance failure and can be less robust against certain attacks. PSS includes a salt and is more secure against padding oracle attacks. 
     - Fix: Update SIGNATURE_ALGORITHM to "RSASSA-PSS" and configure the parameters accordingly when initializing the Signature instance.
     */
    
    private static final int GCM_IV_LENGTH = 12; // 96 bits
    private static final int GCM_TAG_LENGTH = 16; // 128 bits
    
    private final SecureRandom secureRandom;
    // Vulnerability 2: uses a predictable IV counter (under certain conditions)
    private static long ivCounter = System.currentTimeMillis() % 1000000; // initialized to a relatively small value
    
    public CryptoService() {
        this.secureRandom = new SecureRandom();
    }
    
    /**
     * Encryption result — contains the ciphertext and IV.
     */
    public static class EncryptionResult {
        private final byte[] encryptedData;
        private final byte[] iv;
        
        public EncryptionResult(byte[] encryptedData, byte[] iv) {
            this.encryptedData = encryptedData;
            this.iv = iv;
        }
        
        public byte[] getEncryptedData() { return encryptedData; }
        public byte[] getIv() { return iv; }
        
        /**
         * Convert to Base64 string format: iv:encryptedData
         */
        public String toBase64String() {
            String ivBase64 = Base64.getEncoder().encodeToString(iv);
            String dataBase64 = Base64.getEncoder().encodeToString(encryptedData);
            return ivBase64 + ":" + dataBase64;
        }
        
        /**
         * Create EncryptionResult from a Base64 string.
         */
        public static EncryptionResult fromBase64String(String base64String) {
            String[] parts = base64String.split(":", 2);
            if (parts.length != 2) {
                throw new IllegalArgumentException("Invalid encrypted data format");
            }
            
            byte[] iv = Base64.getDecoder().decode(parts[0]);
            byte[] encryptedData = Base64.getDecoder().decode(parts[1]);
            return new EncryptionResult(encryptedData, iv);
        }
    }
    
    /**
     * RSA encryption.
     */
    public byte[] encryptWithRSA(byte[] data, PublicKey publicKey) throws Exception {
        Cipher cipher = Cipher.getInstance(RSA_TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, publicKey);
        return cipher.doFinal(data);
    }
    
    /**
     * RSA decryption.
     */
    public byte[] decryptWithRSA(byte[] encryptedData, PrivateKey privateKey) throws Exception {
        Cipher cipher = Cipher.getInstance(RSA_TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, privateKey);
        return cipher.doFinal(encryptedData);
    }
    
    /**
     * AES-GCM encryption.
     */
    public EncryptionResult encryptWithAES(String plaintext, SecretKey secretKey) throws Exception {
        return encryptWithAES(plaintext.getBytes(StandardCharsets.UTF_8), secretKey);
    }
    
    /**
     * AES-GCM encryption (byte array).
     */
    public EncryptionResult encryptWithAES(byte[] data, SecretKey secretKey) throws Exception {
        byte[] iv = new byte[GCM_IV_LENGTH];
        
        // Vulnerability 2: under certain conditions, use a predictable IV
        // When the data length is less than 32 bytes, generate the IV via a counter (a critical security flaw)
        /*
        FEEDBACK: SECURITY RISKS: Predictable IV in AES
        - Note: the group has already labelled this as a vulnerability in the code.
        - For short messages, the code uses a counter-based IV for AES-GCM encryption, which is highly insecure. 
        - Risks
        + GCM requires unique, unpredictable IVs; a repeated IV with the same key can catastrophically break confidentiality and integrity.
        + An attacker could predict IVs and potentially replay or decrypt messages if IVs repeat. 
        - Fix:
        + Always use a cryptographically secure random IV for every AES-GCM encryption
        + Remove the counter logic entirely and use secureRandom.nextBytes(iv) for all data sizes. 
        */
        if (data.length < 32) {
            // Use a counter to generate the IV, which can lead to IV reuse
            synchronized (CryptoService.class) {
                ivCounter++;
                // Convert the counter to a 12-byte IV
                long counter = ivCounter;
                for (int i = 0; i < 8 && i < GCM_IV_LENGTH; i++) {
                    iv[i] = (byte) (counter >>> (i * 8));
                }
                // Remaining bytes left as zeros
            }
        } else {
            // For larger payloads, use a secure random IV
            secureRandom.nextBytes(iv);
        }
        
        // Initialize cipher
        Cipher cipher = Cipher.getInstance(AES_TRANSFORMATION);
        GCMParameterSpec gcmSpec = new GCMParameterSpec(GCM_TAG_LENGTH * 8, iv);
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, gcmSpec);
        
        // Encrypt
        byte[] encryptedData = cipher.doFinal(data);
        
        return new EncryptionResult(encryptedData, iv);
    }
    
    /**
     * AES-GCM decryption.
     */
    public String decryptWithAES(EncryptionResult encryptionResult, SecretKey secretKey) throws Exception {
        byte[] decryptedData = decryptWithAESToBytes(encryptionResult, secretKey);
        return new String(decryptedData, StandardCharsets.UTF_8);
    }
    
    /**
     * AES-GCM decryption (returns raw bytes).
     */
    public byte[] decryptWithAESToBytes(EncryptionResult encryptionResult, SecretKey secretKey) throws Exception {
        // Initialize cipher
        Cipher cipher = Cipher.getInstance(AES_TRANSFORMATION);
        GCMParameterSpec gcmSpec = new GCMParameterSpec(GCM_TAG_LENGTH * 8, encryptionResult.getIv());
        cipher.init(Cipher.DECRYPT_MODE, secretKey, gcmSpec);
        
        // Decrypt
        return cipher.doFinal(encryptionResult.getEncryptedData());
    }
    
    /**
     * Digital signature.
     */
    public byte[] sign(byte[] data, PrivateKey privateKey) throws Exception {
        Signature signature = Signature.getInstance(SIGNATURE_ALGORITHM);
        signature.initSign(privateKey);
        signature.update(data);
        return signature.sign();
    }
    
    /**
     * Verify a digital signature.
     */
    public boolean verifySignature(byte[] data, byte[] signatureBytes, PublicKey publicKey) throws Exception {
        Signature signature = Signature.getInstance(SIGNATURE_ALGORITHM);
        signature.initVerify(publicKey);
        signature.update(data);
        return signature.verify(signatureBytes);
    }
    
    /**
     * Compute SHA-256 hash.
     */
    public byte[] hash(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return digest.digest(data);
    }
    
    /**
     * Compute SHA-256 hash of a string.
     */
    public String hashString(String input) throws Exception {
        byte[] hash = hash(input.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(hash);
    }
    
    /**
     * Generate random bytes.
     */
    public byte[] generateRandomBytes(int length) {
        byte[] bytes = new byte[length];
        secureRandom.nextBytes(bytes);
        return bytes;
    }
    
    /**
     * Constant-time comparison for byte arrays.
     */
    public boolean secureEquals(byte[] a, byte[] b) {
        if (a.length != b.length) {
            return false;
        }
        
        int result = 0;
        for (int i = 0; i < a.length; i++) {
            result |= a[i] ^ b[i];
        }
        return result == 0;
    }
    
    /**
     * Clear sensitive data in place.
     */
    public void clearSensitiveData(byte[] data) {
        if (data != null) {
            for (int i = 0; i < data.length; i++) {
                data[i] = 0;
            }
        }
    }
    
    /**
     * Verify key strength.
     */
    public boolean isKeyStrengthSufficient(PublicKey publicKey) {
        if (publicKey.getAlgorithm().equals("RSA")) {
            // Check RSA key length
            return publicKey.getEncoded().length >= 256; // roughly corresponds to 2048 bits
        }
        return true; // other algorithms assumed safe for now
    }
    
    /**
     * Create an HMAC.
     */
    public byte[] createHMAC(byte[] data, SecretKey key) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(key);
        return mac.doFinal(data);
    }
    
    /**
     * Verify an HMAC.
     */
    public boolean verifyHMAC(byte[] data, byte[] expectedHMAC, SecretKey key) throws Exception {
        byte[] computedHMAC = createHMAC(data, key);
        return secureEquals(computedHMAC, expectedHMAC);
    }
}
