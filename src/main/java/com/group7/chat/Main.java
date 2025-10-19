package com.group7.chat;

import java.util.Scanner;

public class Main {

    public static void main(String[] args) {
        // Default port number, can be read from command line arguments
        int port = 8080;
        if (args.length > 0) {
            try {
                port = Integer.parseInt(args[0]);
            } catch (NumberFormatException e) {
                System.err.println("Port number argument must be an integer. Using default port " + port);
            }
        }

        // Create and start the node
        Node node = new Node(port);
        
        // If other node addresses are provided, add them as known peers
        for (int i = 1; i < args.length; i++) {
            node.addKnownPeer(args[i]);
        }
        
        node.start();
        
        // Add shutdown hook to ensure proper cleanup when the program exits
        Runtime.getRuntime().addShutdownHook(new Thread(node::stop));
        
        // Simple command line interface
        Scanner scanner = new Scanner(System.in);
        System.out.println("\n=== P2P Chat Node Started ===");
        System.out.println("Node ID: " + node.getNodeId());
        System.out.println("Listening Port: " + node.getPort());
        System.out.println("\nAvailable commands:");
        System.out.println("  connect <host:port> - Connect to the specified node");
        System.out.println("  send <message>      - Send a message to all connected nodes");
        System.out.println("  status              - Show current status");
        System.out.println("  quit                - Exit the program");
        System.out.println("\nEnter a command:");
        
        while (true) {
            System.out.print("> ");
            String input = scanner.nextLine().trim();
            
            if (input.isEmpty()) {
                continue;
            }
            
            String[] parts = input.split(" ", 2);
            String command = parts[0].toLowerCase();
            
            switch (command) {
                case "connect":
                    if (parts.length < 2) {
                        System.out.println("Usage: connect <host:port>");
                    } else {
                        String address = parts[1];
                        if (node.connectToPeer(address)) {
                            System.out.println("Connection successful!");
                        } else {
                            System.out.println("Connection failed!");
                        }
                    }
                    break;
                    
                case "send":
                    if (parts.length < 2) {
                        System.out.println("Usage: send <message>");
                    } else {
                        String message = parts[1];
                        node.sendChatMessage(message);
                    }
                    break;
                    
                case "status":
                    System.out.println("Node status:");
                    System.out.println("  Node ID: " + node.getNodeId());
                    System.out.println("  Listening Port: " + node.getPort());
                    System.out.println("  Connection Count: " + node.getConnectionCount());
                    break;
                    
                case "quit":
                case "exit":
                    System.out.println("Shutting down node...");
                    node.stop();
                    scanner.close();
                    System.exit(0);
                    break;
                    
                default:
                    System.out.println("Unknown command: " + command);
                    System.out.println("Type 'quit' to exit the program");
                    break;
            }
        }
    }
}
