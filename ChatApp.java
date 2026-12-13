import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;

/**
 * ChatApp.java
 *
 * A single-file Java client/server chat application.
 *
 * Compile:
 *   javac ChatApp.java
 *
 * Start the server:
 *   java ChatApp server [port]
 *
 * Start a client:
 *   java ChatApp client [host] [port]
 *
 * Example:
 *   java ChatApp server 5000
 *   java ChatApp client localhost 5000
 *
 * Protocol (one command per line):
 *   Client -> Server: LOGIN username
 *   Server -> Client: OK LOGIN username | ERR message
 *   Client -> Server: MSG message
 *   Server -> All:    MSG username message
 *   Client -> Server: USERS
 *   Server -> Client: USERS name1,name2,...
 *   Client -> Server: PING
 *   Server -> Client: PONG
 *   Client -> Server: QUIT
 *   Server -> Client: BYE
 *
 * Usernames may contain letters, digits, underscore and hyphen.
 * Messages are UTF-8 text; newlines are not supported inside a message.
 */
public class ChatApp {
    private static final int DEFAULT_PORT = 5000;

    public static void main(String[] args) {
        String mode = args.length == 0 ? "client" : args[0].toLowerCase();

        if ("server".equals(mode)) {
            int port = args.length >= 2 ? parsePort(args[1]) : DEFAULT_PORT;
            if (port < 1 || port > 65535) {
                System.err.println("Invalid port. Use a value from 1 to 65535.");
                return;
            }
            ChatServer server = new ChatServer(port);
            server.start();
        } else if ("client".equals(mode)) {
            String host = args.length >= 2 ? args[1] : "localhost";
            int port = args.length >= 3 ? parsePort(args[2]) : DEFAULT_PORT;
            if (port < 1 || port > 65535) {
                System.err.println("Invalid port. Use a value from 1 to 65535.");
                return;
            }
            SwingUtilities.invokeLater(() -> new ChatClientWindow(host, port).setVisible(true));
        } else {
            System.out.println("Usage:");
            System.out.println("  java ChatApp server [port]");
            System.out.println("  java ChatApp client [host] [port]");
        }
    }

    private static int parsePort(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    // ---------------------------------------------------------------------
    // SERVER
    // ---------------------------------------------------------------------

    static final class ChatServer {
        private final int port;
        private final ExecutorService clientPool;
        private final Map<String, ClientHandler> users = new ConcurrentHashMap<>();
        private volatile boolean running;
        private ServerSocket serverSocket;

        ChatServer(int port) {
            this.port = port;
            int poolSize = Math.max(4, Runtime.getRuntime().availableProcessors() * 2);
            this.clientPool = Executors.newFixedThreadPool(poolSize);
        }

        void start() {
            try (ServerSocket socket = new ServerSocket(port)) {
                serverSocket = socket;
                running = true;
                System.out.println("Chat server listening on port " + port);
                System.out.println("Thread pool size: " +
                        Math.max(4, Runtime.getRuntime().availableProcessors() * 2));
                System.out.println("Press Ctrl+C to stop the server.");

                Runtime.getRuntime().addShutdownHook(new Thread(this::stop));

                while (running) {
                    try {
                        Socket clientSocket = serverSocket.accept();
                        clientSocket.setKeepAlive(true);
                        clientSocket.setTcpNoDelay(true);
                        System.out.println("Connection from " + clientSocket.getRemoteSocketAddress());
                        clientPool.execute(new ClientHandler(this, clientSocket));
                    } catch (SocketException ex) {
                        if (running) {
                            System.err.println("Accept failed: " + ex.getMessage());
                        }
                    } catch (RejectedExecutionException ex) {
                        System.err.println("Server is shutting down; rejecting new connection.");
                    }
                }
            } catch (IOException ex) {
                System.err.println("Could not start server: " + ex.getMessage());
            } finally {
                stop();
            }
        }

        boolean register(String username, ClientHandler handler) {
            return users.putIfAbsent(username, handler) == null;
        }

        void unregister(String username, ClientHandler handler) {
            if (username != null) {
                // Remove only if this exact handler owns the username.
                users.remove(username, handler);
            }
        }

        Set<String> getUsernames() {
            return new java.util.TreeSet<>(users.keySet());
        }

        void broadcast(String message, ClientHandler sender) {
            for (ClientHandler handler : users.values()) {
                handler.sendLine(message);
            }
            System.out.println(message);
        }

        void stop() {
            if (!running && clientPool.isShutdown()) {
                return;
            }
            running = false;
            System.out.println("Stopping chat server...");
            try {
                if (serverSocket != null && !serverSocket.isClosed()) {
                    serverSocket.close();
                }
            } catch (IOException ignored) {
            }

            // Ask connected clients to close, then stop the worker pool.
            for (ClientHandler handler : users.values()) {
                handler.shutdownFromServer();
            }
            clientPool.shutdown();
            try {
                if (!clientPool.awaitTermination(3, TimeUnit.SECONDS)) {
                    clientPool.shutdownNow();
                }
            } catch (InterruptedException ex) {
                clientPool.shutdownNow();
                Thread.currentThread().interrupt();
            }
            users.clear();
            System.out.println("Chat server stopped.");
        }
    }

    static final class ClientHandler implements Runnable {
        private final ChatServer server;
        private final Socket socket;
        private BufferedReader in;
        private PrintWriter out;
        private volatile boolean connected = true;
        private String username;

        ClientHandler(ChatServer server, Socket socket) {
            this.server = server;
            this.socket = socket;
        }

        @Override
        public void run() {
            try {
                in = new BufferedReader(new InputStreamReader(
                        socket.getInputStream(), StandardCharsets.UTF_8));
                out = new PrintWriter(new OutputStreamWriter(
                        socket.getOutputStream(), StandardCharsets.UTF_8), true);

                sendLine("INFO Welcome. Please log in using: LOGIN username");
                String line;
                while (connected && (line = in.readLine()) != null) {
                    handleCommand(line);
                }
            } catch (IOException ex) {
                if (connected) {
                    System.out.println("Client connection error: " + ex.getMessage());
                }
            } finally {
                cleanup();
            }
        }

        private void handleCommand(String line) {
            if (line == null || line.trim().isEmpty()) {
                sendLine("ERR Empty command.");
                return;
            }

            String trimmed = line.trim();
            int firstSpace = trimmed.indexOf(' ');
            String command = (firstSpace < 0 ? trimmed : trimmed.substring(0, firstSpace))
                    .toUpperCase();
            String argument = firstSpace < 0 ? "" : trimmed.substring(firstSpace + 1).trim();

            switch (command) {
                case "LOGIN":
                    handleLogin(argument);
                    break;
                case "MSG":
                    handleMessage(argument);
                    break;
                case "USERS":
                    if (!requireLogin()) return;
                    sendLine("USERS " + String.join(",", server.getUsernames()));
                    break;
                case "PING":
                    sendLine("PONG");
                    break;
                case "QUIT":
                    sendLine("BYE");
                    connected = false;
                    closeSocket();
                    break;
                default:
                    sendLine("ERR Unknown command. Use LOGIN, MSG, USERS, PING or QUIT.");
            }
        }

        private void handleLogin(String requestedName) {
            if (username != null) {
                sendLine("ERR You are already logged in as " + username + ".");
                return;
            }
            if (!requestedName.matches("[A-Za-z0-9_-]{3,20}")) {
                sendLine("ERR Username must be 3-20 characters: letters, digits, _ or -.");
                return;
            }
            if (!server.register(requestedName, this)) {
                sendLine("ERR Username is already in use.");
                return;
            }

            username = requestedName;
            sendLine("OK LOGIN " + username);
            server.broadcast("INFO " + username + " joined the chat.", this);
        }

        private void handleMessage(String message) {
            if (!requireLogin()) return;
            if (message.isEmpty()) {
                sendLine("ERR Message cannot be empty.");
                return;
            }
            if (message.length() > 2000) {
                sendLine("ERR Message is too long (maximum 2000 characters).");
                return;
            }
            server.broadcast("MSG " + username + " " + message, this);
        }

        private boolean requireLogin() {
            if (username == null) {
                sendLine("ERR Please log in first using LOGIN username.");
                return false;
            }
            return true;
        }

        synchronized void sendLine(String message) {
            if (out != null && connected) {
                out.println(message);
                if (out.checkError()) {
                    connected = false;
                    closeSocket();
                }
            }
        }

        void shutdownFromServer() {
            sendLine("INFO Server is shutting down.");
            connected = false;
            closeSocket();
        }

        private void cleanup() {
            connected = false;
            String oldName = username;
            username = null;
            server.unregister(oldName, this);
            if (oldName != null) {
                server.broadcast("INFO " + oldName + " left the chat.", this);
            }
            closeSocket();
        }

        private void closeSocket() {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    // ---------------------------------------------------------------------
    // SWING CLIENT
    // ---------------------------------------------------------------------

    static final class ChatClientWindow extends JFrame {
        private final String host;
        private final int port;

        private final JTextField hostField;
        private final JTextField portField;
        private final JTextField usernameField;
        private final JTextField messageField;
        private final JTextArea chatArea;
        private final JTextArea usersArea;
        private final JLabel statusLabel;

        private Socket socket;
        private BufferedReader in;
        private PrintWriter out;
        private Thread readerThread;
        private volatile boolean connected;
        private volatile boolean loggedIn;

        ChatClientWindow(String host, int port) {
            super("Java Client-Server Chat");
            this.host = host;
            this.port = port;

            setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            setSize(760, 520);
            setMinimumSize(new Dimension(620, 420));
            setLocationRelativeTo(null);

            hostField = new JTextField(host, 12);
            portField = new JTextField(String.valueOf(port), 5);
            usernameField = new JTextField(10);
            messageField = new JTextField();
            chatArea = new JTextArea();
            usersArea = new JTextArea();
            statusLabel = new JLabel("Disconnected");

            buildInterface();
            setInputState(false);

            addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    disconnect();
                    dispose();
                }
            });
        }

        private void buildInterface() {
            JPanel root = new JPanel(new BorderLayout(8, 8));
            root.setBorder(new EmptyBorder(10, 10, 10, 10));
            setContentPane(root);

            JPanel connectionPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
            connectionPanel.setBorder(BorderFactory.createTitledBorder("Connection"));
            connectionPanel.add(new JLabel("Host:"));
            connectionPanel.add(hostField);
            connectionPanel.add(new JLabel("Port:"));
            connectionPanel.add(portField);
            connectionPanel.add(new JLabel("Username:"));
            connectionPanel.add(usernameField);

            JButton connectButton = new JButton("Connect / Login");
            JButton disconnectButton = new JButton("Disconnect");
            connectionPanel.add(connectButton);
            connectionPanel.add(disconnectButton);
            root.add(connectionPanel, BorderLayout.NORTH);

            chatArea.setEditable(false);
            chatArea.setLineWrap(true);
            chatArea.setWrapStyleWord(true);
            chatArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));

            usersArea.setEditable(false);
            usersArea.setLineWrap(true);
            usersArea.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));

            JScrollPane chatScroll = new JScrollPane(chatArea);
            chatScroll.setBorder(BorderFactory.createTitledBorder("Chat messages"));

            JScrollPane usersScroll = new JScrollPane(usersArea);
            usersScroll.setBorder(BorderFactory.createTitledBorder("Online users"));
            usersScroll.setPreferredSize(new Dimension(155, 100));

            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, chatScroll, usersScroll);
            split.setResizeWeight(0.78);
            root.add(split, BorderLayout.CENTER);

            JPanel bottom = new JPanel(new BorderLayout(8, 5));
            JPanel messagePanel = new JPanel(new BorderLayout(6, 0));
            messagePanel.add(messageField, BorderLayout.CENTER);
            JButton sendButton = new JButton("Send");
            messagePanel.add(sendButton, BorderLayout.EAST);
            bottom.add(messagePanel, BorderLayout.CENTER);
            bottom.add(statusLabel, BorderLayout.SOUTH);
            root.add(bottom, BorderLayout.SOUTH);

            connectButton.addActionListener(e -> connectAndLogin());
            disconnectButton.addActionListener(e -> disconnect());
            sendButton.addActionListener(e -> sendMessage());
            messageField.addActionListener(e -> sendMessage());
        }

        private void connectAndLogin() {
            if (connected) {
                JOptionPane.showMessageDialog(this, "Already connected.");
                return;
            }

            String selectedHost = hostField.getText().trim();
            String selectedUsername = usernameField.getText().trim();
            int selectedPort;
            try {
                selectedPort = Integer.parseInt(portField.getText().trim());
            } catch (NumberFormatException ex) {
                showError("Port must be a number.");
                return;
            }

            if (selectedHost.isEmpty()) {
                showError("Enter a server host.");
                return;
            }
            if (selectedPort < 1 || selectedPort > 65535) {
                showError("Port must be between 1 and 65535.");
                return;
            }
            if (!selectedUsername.matches("[A-Za-z0-9_-]{3,20}")) {
                showError("Username must be 3-20 characters: letters, digits, _ or -.");
                return;
            }

            appendChat("Connecting to " + selectedHost + ":" + selectedPort + "...");
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress(selectedHost, selectedPort), 5000);
                socket.setKeepAlive(true);
                socket.setTcpNoDelay(true);

                in = new BufferedReader(new InputStreamReader(
                        socket.getInputStream(), StandardCharsets.UTF_8));
                out = new PrintWriter(new OutputStreamWriter(
                        socket.getOutputStream(), StandardCharsets.UTF_8), true);

                connected = true;
                setStatus("Connected; logging in...");
                setConnectionFieldsEnabled(false);

                readerThread = new Thread(this::readServerMessages, "chat-client-reader");
                readerThread.setDaemon(true);
                readerThread.start();

                sendRaw("LOGIN " + selectedUsername);
            } catch (IOException ex) {
                appendChat("Connection failed: " + ex.getMessage());
                closeConnection(false);
                showError("Could not connect to server: " + ex.getMessage());
            }
        }

        private void readServerMessages() {
            try {
                String line;
                while (connected && (line = in.readLine()) != null) {
                    final String message = line;
                    SwingUtilities.invokeLater(() -> handleServerMessage(message));
                }
                if (connected) {
                    SwingUtilities.invokeLater(() -> {
                        appendChat("Server connection closed.");
                        closeConnection(false);
                    });
                }
            } catch (IOException ex) {
                if (connected) {
                    SwingUtilities.invokeLater(() -> {
                        appendChat("Connection lost: " + ex.getMessage());
                        closeConnection(false);
                    });
                }
            }
        }

        private void handleServerMessage(String line) {
            if (line.startsWith("OK LOGIN ")) {
                loggedIn = true;
                setInputState(true);
                setStatus("Logged in as " + line.substring("OK LOGIN ".length()));
                appendChat("You are now logged in.");
                sendRaw("USERS");
            } else if (line.startsWith("ERR ")) {
                appendChat("[Error] " + line.substring(4));
                if (line.toLowerCase().contains("username is already in use")) {
                    setStatus("Username is already in use. Try another one.");
                }
            } else if (line.startsWith("MSG ")) {
                String content = line.substring(4);
                int space = content.indexOf(' ');
                if (space > 0) {
                    appendChat(content.substring(0, space) + ": " + content.substring(space + 1));
                } else {
                    appendChat(content);
                }
            } else if (line.startsWith("USERS ")) {
                String names = line.substring(6);
                usersArea.setText(names.isEmpty() ? "(no users online)" : names.replace(",", "\n"));
            } else if (line.equals("PONG")) {
                appendChat("[Server] PONG received.");
            } else if (line.equals("BYE")) {
                appendChat("Disconnected from server.");
                closeConnection(false);
            } else if (line.startsWith("INFO ")) {
                appendChat("[Info] " + line.substring(5));
                if (line.toLowerCase().contains("shutting down")) {
                    setStatus("Server is shutting down...");
                }
            } else {
                appendChat("[Server] " + line);
            }
        }

        private void sendMessage() {
            if (!connected || !loggedIn) {
                showError("Connect and log in before sending messages.");
                return;
            }
            String message = messageField.getText().trim();
            if (message.isEmpty()) return;
            if (message.length() > 2000) {
                showError("Message is too long (maximum 2000 characters).");
                return;
            }
            sendRaw("MSG " + message);
            messageField.setText("");
        }

        private void sendRaw(String command) {
            PrintWriter writer = out;
            if (writer != null && connected) {
                writer.println(command);
                if (writer.checkError()) {
                    appendChat("Could not send data; connection may be lost.");
                    closeConnection(false);
                }
            }
        }

        private void disconnect() {
            if (connected && out != null) {
                try {
                    out.println("QUIT");
                } catch (Exception ignored) {
                }
            }
            closeConnection(true);
        }

        private void closeConnection(boolean showStatus) {
            boolean wasConnected = connected;
            connected = false;
            loggedIn = false;

            try {
                if (socket != null) socket.close();
            } catch (IOException ignored) {
            }
            try {
                if (in != null) in.close();
            } catch (IOException ignored) {
            }
            if (out != null) out.close();

            socket = null;
            in = null;
            out = null;

            setInputState(false);
            setConnectionFieldsEnabled(true);
            usersArea.setText("");
            if (showStatus || wasConnected) {
                setStatus("Disconnected");
            }
        }

        private void setInputState(boolean enabled) {
            messageField.setEnabled(enabled);
        }

        private void setConnectionFieldsEnabled(boolean enabled) {
            hostField.setEnabled(enabled);
            portField.setEnabled(enabled);
            usernameField.setEnabled(enabled);
        }

        private void appendChat(String text) {
            chatArea.append(text + "\n");
            chatArea.setCaretPosition(chatArea.getDocument().getLength());
        }

        private void setStatus(String text) {
            statusLabel.setText("Status: " + text);
        }

        private void showError(String message) {
            JOptionPane.showMessageDialog(this, message, "Chat application",
                    JOptionPane.ERROR_MESSAGE);
        }
    }
}
