package com.group7.chat;

import java.io.File;

/**
 * File transfer test program
 */
public class FileTransferTest {
    
    public static void main(String[] args) {
        System.out.println("======================================");
        System.out.println("P2P File Transfer Function Test");
        System.out.println("======================================");
        
        try {
            // Create two nodes
            System.out.println("Creating test nodes...");
            
            Node node1 = new Node(8080);
            Node node2 = new Node(8081);
            
            System.out.println("Node1 ID: " + node1.getNodeId().toString().substring(0, 8) + "...");
            System.out.println("Node2 ID: " + node2.getNodeId().toString().substring(0, 8) + "...");
            
            // Start nodes
            System.out.println("Starting nodes...");
            node1.start();
            node2.start();
            
            // Wait for nodes to start
            Thread.sleep(2000);
            
            // Connect nodes
            System.out.println("Connecting nodes...");
            node2.connectToPeer("127.0.0.1:8080");
            
            // Wait for connection to establish
            Thread.sleep(1000);
            
            // Check connection status
            System.out.println("Node1 connection count: " + node1.getConnections().size());
            System.out.println("Node2 connection count: " + node2.getConnections().size());
            
            if (node1.getConnections().size() > 0 && node2.getConnections().size() > 0) {
                System.out.println("Connection established successfully!");
                
                // Create test file reference
                File testFile = new File("/home/ubuntu/P2pChat/test-file.txt");
                if (testFile.exists()) {
                    System.out.println("Test file: " + testFile.getName() + " (" + testFile.length() + " bytes)");
                    
                    // Test file transfer
                    System.out.println("Starting file transfer test...");
                    node2.getFileTransferService().sendFile("broadcast", testFile, "received-" + testFile.getName());
                    
                    // Wait for transfer to complete
                    Thread.sleep(3000);
                    
                    System.out.println("File transfer test completed");
                } else {
                    System.out.println("Test file does not exist: " + testFile.getAbsolutePath());
                }
            } else {
                System.out.println("Node connection failed");
            }
            
            // Stop nodes
            System.out.println("Stopping nodes...");
            node1.stop();
            node2.stop();
            
            System.out.println("Test finished");
            
        } catch (Exception e) {
            System.err.println("An error occurred during the test: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
