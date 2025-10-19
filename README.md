# Secure P2P Chat Application

A fully functional **secure P2P chat application** developed with Java and JavaFX.  
Supports group chat, private chat, file transfer, with a strong security architecture and a true distributed network design.

##  Quick Start

### Method 1: One-Click Start (Recommended)

**Windows Users:**

# Smart start (auto-select GUI or CLI)
start.bat

# Start GUI version only
start-gui-only.bat


**Linux/Mac Users:**

# Smart start (auto-select GUI or CLI)
./start.sh

# Start GUI version only
scripts/start-gui.sh

> **Note:** If you see a command-line interface instead of GUI, your Java environment lacks JavaFX support. See JavaFX troubleshooting below.

### Method 2: Manual Run


# Compile project
mvn clean package

# Run GUI version
java --module-path . --add-modules javafx.controls,javafx.fxml -jar target/p2p-chat-1.0-SNAPSHOT.jar

# Or run CLI version
java -cp target/classes com.group7.chat.Main


##  Troubleshooting

### Issue 1: CLI shows up instead of GUI

**Symptom:** Running `start.bat` opens a black command-line window instead of GUI.
**Reason:** Your Java environment lacks JavaFX support, script falls back to CLI.
**Solution:** See "Issue 2: Missing JavaFX Runtime Components."

### Issue 2: Missing JavaFX Runtime Components

**Error Message:** `Error: JavaFX runtime components are missing` or `Module javafx.controls not found`

**Solution:**

**First check if JavaFX is installed:**


# Windows
check-javafx.bat

# Linux/Mac
./check-javafx.sh


1. **Easiest method (recommended):**

   * Download Java bundled with JavaFX: [https://www.azul.com/downloads/?package=jdk-fx](https://www.azul.com/downloads/?package=jdk-fx)
   * Choose "Azul Zulu JDK FX" for your OS
   * Install and re-run `start.bat`

2. **Quick test method:**

   # Windows
   scripts\start-cli.bat

# Linux/Mac
   scripts/start-cli.sh


3. **Manual JavaFX installation:**

   * Download JavaFX SDK: [https://openjfx.io/](https://openjfx.io/)
   * Extract to a directory (e.g., `C:\javafx-sdk-17.0.2`)
   * Run:

   java --module-path "C:\javafx-sdk-17.0.2\lib" --add-modules javafx.controls,javafx.fxml -jar target\p2p-chat-1.0-SNAPSHOT.jar

### Issue 3: JAR File Not Found

**Error Message:** `Unable to access jarfile`

**Solution:**

# First compile project
mvn clean package

# Then run
start.bat  # Windows
./start.sh # Linux/Mac


### Issue 4: Build Failure

**Solution:**

# Ensure Java version is correct
java -version  # Requires Java 11+

# Clean and rebuild
mvn clean compile package


##  Project Structure


P2pChat/
├── src/                          # Source code
├── target/                       # Build output
├── start.bat / start.sh          # Main startup scripts
├── scripts/                      # Other launch scripts
│   ├── start-cli.bat/sh          # CLI version
│   ├── start-gui.bat/sh          # GUI version
│   └── start-simple.bat/sh       # Simplified version
├── testing/                      # Testing tools
│   ├── test-launcher.bat         # Test suite main menu
│   ├── multi-gui-test.bat/sh     # Multi-GUI instance test
│   ├── multi-cli-test.bat/sh     # Multi-CLI instance test
│   └── TESTING_GUIDE.md          # Detailed testing guide
├── documentation/                # Documentation
│   ├── INSTALL_JAVAFX.md         # JavaFX installation guide
│   ├── SECURITY_*.md             # Security docs
│   └── PROJECT_*.md              # Project docs
└── README.md                     # This file


##  Usage Guide

### Testing P2P Features (Recommended First)

**Multi-GUI Test (recommended):**


# Windows - launch test suite
testing\test-launcher.bat

# Or directly launch multi-GUI test
testing\multi-gui-test.bat

# Linux/Mac - multi-GUI test
testing/multi-gui-test.sh

**Multi-CLI Test (no JavaFX required):**


# Windows
testing\multi-cli-test.bat

# Linux/Mac
testing/multi-cli-test.sh


**Quick 3-Node Test:**


# Windows
testing\quick-test.bat

# Linux/Mac
testing/quick-test.sh


**Manual different ports:**


# Node 1 (port 8080)
java -cp target\classes com.group7.chat.Main 8080

# Node 2 (port 8081, connects to Node 1)
java -cp target\classes com.group7.chat.Main 8081 localhost:8080

# GUI version with specific port
java --module-path . --add-modules javafx.controls,javafx.fxml -jar target\p2p-chat-1.0-SNAPSHOT.jar 8081


### GUI Mode

When launched you will see:

* Modern chat interface
* Online member list
* Group and private chat
* File transfer
* Secure encryption status display

### CLI Mode

Available commands:

* `connect <host:port>` - Connect to another node
* `send <message>` - Send message
* `status` - Show status
* `quit` - Exit

##  Security Features

* **End-to-End Encryption (E2EE):** RSA-2048 + AES-256-GCM
* **Distributed Network:** Kademlia-based overlay protocol
* **Secure File Transfer:** Encrypted file transfer channels
* **Forward Secrecy:** Dynamic key exchange
* **Integrity Check:** Protects against tampering & replay attacks

##  Developer Info

### Build Requirements

* Java 11 or later
* Maven 3.6+
* JavaFX (for GUI mode)

### Run Tests

mvn test


### Create Release


mvn clean package





**Quick Start:** Double-click `start.bat` (Windows) or run `./start.sh` (Linux/Mac)