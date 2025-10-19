#!/bin/bash

echo "========================================"
echo "P2P Chat Update and Test Script"
echo "========================================"

echo "1. Updating code..."
git pull origin main
if [ $? -ne 0 ]; then
    echo "Update failed, please check your network connection"
    exit 1
fi

echo "2. Cleaning and recompiling..."
mvn clean compile
if [ $? -ne 0 ]; then
    echo "Compilation failed, please check the code"
    exit 1
fi

echo "3. Checking if key files exist..."
if [ -f "src/main/java/com/group7/chat/FileTransferService.java" ]; then
    echo "✓ FileTransferService.java exists"
else
    echo "✗ FileTransferService.java does not exist"
fi

if [ -f "src/main/java/com/group7/chat/AddressParsingTest.java" ]; then
    echo "✓ AddressParsingTest.java exists"
else
    echo "✗ AddressParsingTest.java does not exist"
fi

echo "4. Running address parsing test..."
java -cp target/classes com.group7.chat.AddressParsingTest

echo "========================================"
echo "Update complete! Now you can test the file transfer feature"
echo ""
echo "Startup commands:"
echo "Node 1: java --module-path . --add-modules javafx.controls,javafx.fxml -jar target/p2p-chat-1.0-SNAPSHOT.jar 8080"
echo "Node 2: java --module-path . --add-modules javafx.controls,javafx.fxml -jar target/p2p-chat-1.0-SNAPSHOT.jar 8081"
echo "========================================"
