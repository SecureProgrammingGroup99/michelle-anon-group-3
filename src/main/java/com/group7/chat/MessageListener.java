package com.group7.chat;

/**
 * Message listener interface, used for communication between GUI and network layer.
 */
public interface MessageListener {
    
    /**
     * Called when a group chat message is received.
     */
    void onChatMessageReceived(String senderId, String content);
    
    /**
     * Called when a private chat message is received.
     */
    void onPrivateChatMessageReceived(String senderId, String content);
    
    /**
     * Called when a file transfer request is received.
     */
    void onFileTransferRequest(String senderId, String fileName, long fileSize);
    
    /**
     * Called when the connection status of a node changes.
     */
    void onConnectionStatusChanged(int connectionCount);
    
    /**
     * Called when a system message is received.
     */
    void onSystemMessage(String message);
    
    /**
     * Called when a new member joins.
     */
    void onMemberJoined(String nodeId, String address);
    
    /**
     * Called when a member leaves.
     */
    void onMemberLeft(String nodeId);
}
