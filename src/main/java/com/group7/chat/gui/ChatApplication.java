package com.group7.chat.gui;

import com.group7.chat.Node;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.stage.Stage;

import java.io.IOException;

/**
 * The main class of JavaFX chat application
 */
public class ChatApplication extends Application {
    
    private Node chatNode;
    private EnhancedChatController controller;
    
    @Override
    public void start(Stage primaryStage) throws IOException {
        System.out.println("=== P2P Chat 启动 ===");
        
        // Load the FXML file
        FXMLLoader fxmlLoader = new FXMLLoader(getClass().getResource("/fxml/enhanced-chat-view.fxml"));
        Scene scene = new Scene(fxmlLoader.load(), 1000, 700);
        
        // Load CSS styles
        scene.getStylesheets().add(getClass().getResource("/css/enhanced-chat-style.css").toExternalForm());


        
        // Obtain the controller and set the nodes
        controller = fxmlLoader.getController();
        
        // Create the chat node (default port 8080, can be modified via parameters)
        int port = getPortFromParameters();
        chatNode = new Node(port);
        controller.setNode(chatNode);
        
        // Set the window properties
        primaryStage.setTitle("P2P Chat - " + chatNode.getNodeId());
        primaryStage.setScene(scene);
        primaryStage.setMinWidth(600);
        primaryStage.setMinHeight(400);
        
        // Set the application icon (if any)
        try {
            primaryStage.getIcons().add(new Image(getClass().getResourceAsStream("/images/chat-icon.png")));
        } catch (Exception e) {
            // Ignore if icon file does not exist
        }
        
        // Set the close event handler
        primaryStage.setOnCloseRequest(event -> {
            if (chatNode != null) {
                chatNode.stop();
            }
            Platform.exit();
            System.exit(0);
        });
        
        // Start the chat node
        chatNode.start();
        
        // Process known peers from command line parameters
        addKnownPeersFromParameters();
        
        // Show the window
        primaryStage.show();
    }
    
    /**
     * Obtain the port number from the command-line parameters
     */
    private int getPortFromParameters() {
        try {
            Parameters params = getParameters();
            if (!params.getRaw().isEmpty()) {
                return Integer.parseInt(params.getRaw().get(0));
            }
        } catch (NumberFormatException e) {
            System.err.println("Invalid port number parameter. Use the default port 8080");
        }
        return 8080;
    }
    
    /**
     * Add known peers from the command-line parameters
     */
    private void addKnownPeersFromParameters() {
        Parameters params = getParameters();
        for (int i = 1; i < params.getRaw().size(); i++) {
            String peer = params.getRaw().get(i);
            chatNode.addKnownPeer(peer);
        }
    }
    
    public static void main(String[] args) {
        launch(args);
    }
}
