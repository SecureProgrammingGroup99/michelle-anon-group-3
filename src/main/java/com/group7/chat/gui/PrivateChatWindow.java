package com.group7.chat.gui;

import com.group7.chat.Node;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.io.File;


/**
 * A window class for private chat in the chat application
 */
public class PrivateChatWindow {
    
    private Stage stage;
    private Node chatNode;
    private OnlineMember targetMember;
    private ObservableList<ChatMessage> messages;
    private ListView<ChatMessage> messageListView;
    private TextArea messageInput;
    private Button sendButton;
    private Button fileButton;

    private Label statusLabel;

    
    public PrivateChatWindow(Node chatNode, OnlineMember targetMember) {
        this.chatNode = chatNode;
        this.targetMember = targetMember;
        this.messages = FXCollections.observableArrayList();
        
        initializeWindow();
    }
    
    private void initializeWindow() {
        stage = new Stage();
        stage.setTitle("私聊 - " + targetMember.getDisplayName());
        stage.setWidth(500);
        stage.setHeight(600);
        
        // Create the main layout
        BorderPane root = new BorderPane();
        root.getStyleClass().add("private-chat-window");
        
        // Create the top status bar
        createTopBar(root);
        
        // Create the middle message list
        createMessageArea(root);
        
        // Create the bottom input area
        createInputArea(root);
        
        // Create the scene and apply styles
        Scene scene = new Scene(root);
        scene.getStylesheets().add(getClass().getResource("/css/private-chat-style.css").toExternalForm());

        
        stage.setScene(scene);
        

        
        // Set the window close event handler
        stage.setOnCloseRequest(e -> {
            // Add any cleanup logic here
        });
        
        // Add a welcome message
        addSystemMessage("开始与 " + targetMember.getDisplayName() + " 的私聊");
    }
    
    private void createTopBar(BorderPane root) {
        HBox topBar = new HBox(10);
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.setPadding(new Insets(10));
        topBar.getStyleClass().add("top-bar");
        
        Label titleLabel = new Label("私聊 - " + targetMember.getNodeId());
        titleLabel.getStyleClass().add("chat-title");
        
        statusLabel = new Label("在线");
        statusLabel.getStyleClass().add("status-label");
        
        // Add a file transfer button to the top bar
        Button topFileButton = new Button("发送文件");
        topFileButton.getStyleClass().add("top-file-button");
        topFileButton.setOnAction(e -> handleSendFile());
        
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        
        topBar.getChildren().addAll(titleLabel, statusLabel, spacer, topFileButton);
        root.setTop(topBar);
    }
    
    private void createMessageArea(BorderPane root) {
        messageListView = new ListView<>(messages);
        messageListView.setCellFactory(listView -> new MessageListCell());
        messageListView.getStyleClass().add("private-message-list");
        
        // Set the message list to be non-selectable
        messageListView.getSelectionModel().setSelectionMode(SelectionMode.NONE);
        messageListView.setFocusTraversable(false);
        
        root.setCenter(messageListView);
    }
    
    private void createInputArea(BorderPane root) {
        VBox inputArea = new VBox(10);
        inputArea.setPadding(new Insets(10));
        inputArea.getStyleClass().add("input-area");
        
        // Create the message input area
        messageInput = new TextArea();
        messageInput.setPromptText("Enter a private message... (Press Enter to send, Ctrl+Enter to wrap lines)");
        messageInput.setPrefRowCount(2);
        messageInput.setWrapText(true);
        messageInput.getStyleClass().add("message-input");
        
        // Create the button area
        HBox buttonArea = new HBox(10);
        buttonArea.setAlignment(Pos.CENTER_RIGHT);
        
        fileButton = new Button("file");
        fileButton.getStyleClass().add("file-button");
        fileButton.setOnAction(e -> handleSendFile());
        
        sendButton = new Button("send");
        sendButton.getStyleClass().add("send-button");
        sendButton.setDefaultButton(true);
        sendButton.setOnAction(e -> handleSendMessage());
        
        // Bind the send button status to the input text
        sendButton.disableProperty().bind(messageInput.textProperty().isEmpty());
        
        buttonArea.getChildren().addAll(fileButton, sendButton);
        
        inputArea.getChildren().addAll(messageInput, buttonArea);
        root.setBottom(inputArea);
        
        // Set up keyboard event handlers
        messageInput.setOnKeyPressed(this::handleKeyPressed);
    }
    
    private void handleKeyPressed(javafx.scene.input.KeyEvent event) {
        if (event.getCode() == KeyCode.ENTER) {
            if (event.isShiftDown()) {
                // Shift+Enter
                messageInput.appendText("\n");
                event.consume();
            } else {
                // Enter
                event.consume();
                handleSendMessage();
            }
        }
    }
    

    
    private void handleSendMessage() {
        String messageText = messageInput.getText().trim();
        if (!messageText.isEmpty()) {
            // 添加到界面
            addSentMessage(messageText);
            
            // 发送到网络
            chatNode.sendPrivateMessage(targetMember.getNodeId(), messageText);
            
            // 清空输入框
            messageInput.clear();
        }
    }
    
    private void handleSendFile() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("选择要发送的文件");
        File selectedFile = fileChooser.showOpenDialog(stage);
        
        if (selectedFile != null) {
            addSystemMessage("正在发送文件: " + selectedFile.getName());
            chatNode.sendFileRequest(targetMember.getNodeId(), selectedFile);
        }
    }
    
    /**
     * 添加发送的消息
     */
    public void addSentMessage(String content) {
        Platform.runLater(() -> {
            ChatMessage message = new ChatMessage(chatNode.getNodeId().toString(), content, ChatMessage.MessageType.SENT);
            messages.add(message);
            scrollToBottom();
        });
    }
    
    /**
     * 添加接收的消息
     */
    public void addReceivedMessage(String senderId, String content) {
        Platform.runLater(() -> {
            // 只显示来自目标用户的消息
            if (senderId.equals(targetMember.getNodeId())) {
                ChatMessage message = new ChatMessage(senderId, content, ChatMessage.MessageType.RECEIVED);
                messages.add(message);
                scrollToBottom();
                
                // 如果窗口不在前台，可以添加通知效果
                if (!stage.isFocused()) {
                    stage.setTitle("私聊 - " + targetMember.getNodeId() + " (新消息)");
                }
            }
        });
    }
    
    /**
     * 添加系统消息
     */
    public void addSystemMessage(String content) {
        Platform.runLater(() -> {
            ChatMessage message = new ChatMessage("系统", content, ChatMessage.MessageType.SYSTEM);
            messages.add(message);
            scrollToBottom();
        });
    }
    
    /**
     * 添加文件传输消息
     */
    public void addFileTransferMessage(String senderId, String fileName, boolean isRequest) {
        Platform.runLater(() -> {
            String content = isRequest ? 
                "收到文件传输请求: " + fileName : 
                "文件传输: " + fileName;
            ChatMessage message = new ChatMessage(senderId, content, ChatMessage.MessageType.SYSTEM);
            messages.add(message);
            scrollToBottom();
        });
    }
    
    /**
     * 滚动到底部
     */
    private void scrollToBottom() {
        Platform.runLater(() -> {
            if (!messages.isEmpty()) {
                messageListView.scrollTo(messages.size() - 1);
            }
        });
    }
    
    /**
     * 更新在线状态
     */
    public void updateOnlineStatus(boolean isOnline) {
        Platform.runLater(() -> {
            statusLabel.setText(isOnline ? "在线" : "离线");
            statusLabel.getStyleClass().removeAll("online-status", "offline-status");
            statusLabel.getStyleClass().add(isOnline ? "online-status" : "offline-status");
        });
    }
    
    /**
     * 显示窗口
     */
    public void show() {
        stage.show();
        stage.toFront();
        messageInput.requestFocus();
    }
    
    /**
     * 关闭窗口
     */
    public void close() {
        stage.close();
    }
    
    /**
     * 检查窗口是否显示
     */
    public boolean isShowing() {
        return stage.isShowing();
    }
    
    /**
     * 获取目标成员
     */
    public OnlineMember getTargetMember() {
        return targetMember;
    }
    
    /**
     * 窗口获得焦点时重置标题
     */
    public void onWindowFocused() {
        Platform.runLater(() -> {
            stage.setTitle("私聊 - " + targetMember.getNodeId());
        });
    }
}
