import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.*;

/**
 * MultiClientChat.java
 *
 * Multi-client TCP chat system with a Swing client.
 *
 * Compile:
 *   javac MultiClientChat.java
 *
 * Run server:
 *   java MultiClientChat server [port]
 *
 * Run client:
 *   java MultiClientChat client [host] [port]
 *
 * Example:
 *   java MultiClientChat server 5000
 *   java MultiClientChat client localhost 5000
 *
 * Line-based protocol (UTF-8, one command per line):
 *   Client -> Server: JOIN username
 *   Server -> Client: OK JOIN username
 *   Server -> Client: ERR reason
 *   Client -> Server: MSG message text
 *   Server -> Clients: MSG username message text
 *   Client -> Server: USERS
 *   Server -> Client: USERS username1,username2,...
 *   Client -> Server: QUIT
 *   Server -> Client: BYE
 *   Server -> Clients: EVENT username joined
 *   Server -> Clients: EVENT username left
 *
 * Usernames: 3-20 characters, letters, digits, underscore or hyphen.
 * Messages are limited to 2000 characters and cannot contain line breaks.
 */
public class MultiClientChat {
    private static final int DEFAULT_PORT = 5000;

    public static void main(String[] args) {
        String mode = args.length == 0 ? "client" : args[0].toLowerCase();

        if ("server".equals(mode)) {
            int port = args.length > 1 ? parsePort(args[1]) : DEFAULT_PORT;
            if (!validPort(port)) {
                System.err.println("Port must be between 1 and 65535.");
                return;
            }
            new ChatServer(port).start();
        } else if ("client".equals(mode)) {
            String host = args.length > 1 ? args[1] : "localhost";
            int port = args.length > 2 ? parsePort(args[2]) : DEFAULT_PORT;
            if (!validPort(port)) {
                System.err.println("Port must be between 1 and 65535.");
                return;
            }
            SwingUtilities.invokeLater(() -> new ChatWindow(host, port).setVisible(true));
        } else {
            System.out.println("Usage:");
            System.out.println("  java MultiClientChat server [port]");
            System.out.println("  java MultiClientChat client [host] [port]");
        }
    }

    private static int parsePort(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static boolean validPort(int port) {
        return port >= 1 && port <= 65535;
    }

    // =============================== SERVER ===============================

    private static final class ChatServer {
        private final int port;
        private final ExecutorService clientPool;
        // ConcurrentHashMap is a thread-safe registry. A username maps to its handler.
        private final ConcurrentMap<String, ClientHandler> clients = new ConcurrentHashMap<>();
        private volatile boolean running;
        private ServerSocket serverSocket;

        ChatServer(int port) {
            this.port = port;
            int poolSize = Math.max(4, Runtime.getRuntime().availableProcessors() * 2);
            clientPool = Executors.newFixedThreadPool(poolSize);
        }

        void start() {
            try (ServerSocket listener = new ServerSocket(port)) {
                serverSocket = listener;
                running = true;
                Runtime.getRuntime().addShutdownHook(new Thread(this::stop));
                System.out.println("TCP Chat Server started on port " + port);
                System.out.println("Fixed thread pool size: "
                        + Math.max(4, Runtime.getRuntime().availableProcessors() * 2));
                System.out.println("Press Ctrl+C to stop.");

                while (running) {
                    try {
                        Socket socket = listener.accept();
                        socket.setKeepAlive(true);
                        socket.setTcpNoDelay(true);
                        System.out.println("Accepted: " + socket.getRemoteSocketAddress());
                        clientPool.execute(new ClientHandler(this, socket));
                    } catch (SocketException ex) {
                        if (running) {
                            System.err.println("Socket accept error: " + ex.getMessage());
                        }
                    } catch (RejectedExecutionException ex) {
                        System.err.println("Server is shutting down; connection rejected.");
                    }
                }
            } catch (IOException ex) {
                if (running) {
                    System.err.println("Server error: " + ex.getMessage());
                } else {
                    System.err.println("Could not open server socket: " + ex.getMessage());
                }
            } finally {
                stop();
            }
        }

        boolean addClient(String username, ClientHandler handler) {
            return clients.putIfAbsent(username, handler) == null;
        }

        void removeClient(String username, ClientHandler handler) {
            if (username != null) {
                // Conditional remove prevents an old handler removing a newer session.
                clients.remove(username, handler);
            }
        }

        String userList() {
            return String.join(",", new TreeSet<>(clients.keySet()));
        }

        void broadcast(String protocolLine) {
            for (ClientHandler client : clients.values()) {
                client.send(protocolLine);
            }
            System.out.println(protocolLine);
        }

        void stop() {
            if (!running && clientPool.isShutdown()) {
                return;
            }
            running = false;
            System.out.println("Stopping server...");
            try {
                if (serverSocket != null && !serverSocket.isClosed()) {
                    serverSocket.close();
                }
            } catch (IOException ignored) {
            }

            for (ClientHandler handler : clients.values()) {
                handler.closeFromServer();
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
            clients.clear();
            System.out.println("Server stopped.");
        }
    }

    private static final class ClientHandler implements Runnable {
        private final ChatServer server;
        private final Socket socket;
        private BufferedReader reader;
        private PrintWriter writer;
        private volatile boolean active = true;
        private String username;

        ClientHandler(ChatServer server, Socket socket) {
            this.server = server;
            this.socket = socket;
        }

        @Override
        public void run() {
            try {
                reader = new BufferedReader(new InputStreamReader(
                        socket.getInputStream(), StandardCharsets.UTF_8));
                writer = new PrintWriter(new OutputStreamWriter(
                        socket.getOutputStream(), StandardCharsets.UTF_8), true);

                send("INFO Send JOIN username to enter the chat.");
                String line;
                while (active && (line = reader.readLine()) != null) {
                    process(line);
                }
            } catch (IOException ex) {
                if (active) {
                    System.out.println("Client I/O error: " + ex.getMessage());
                }
            } finally {
                cleanup();
            }
        }

        private void process(String rawLine) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                send("ERR Empty command.");
                return;
            }

            int separator = line.indexOf(' ');
            String command = (separator < 0 ? line : line.substring(0, separator))
                    .toUpperCase();
            String argument = separator < 0 ? "" : line.substring(separator + 1).trim();

            switch (command) {
                case "JOIN":
                    join(argument);
                    break;
                case "MSG":
                    message(argument);
                    break;
                case "USERS":
                    if (requireJoined()) {
                        send("USERS " + server.userList());
                    }
                    break;
                case "QUIT":
                    send("BYE");
                    active = false;
                    closeSocket();
                    break;
                default:
                    send("ERR Unknown command. Valid commands: JOIN, MSG, USERS, QUIT.");
            }
        }

        private void join(String requestedName) {
            if (username != null) {
                send("ERR You have already joined as " + username + ".");
                return;
            }
            if (!requestedName.matches("[A-Za-z0-9_-]{3,20}")) {
                send("ERR Username must be 3-20 characters (letters, digits, _ or -).");
                return;
            }
            if (!server.addClient(requestedName, this)) {
                send("ERR Username already exists. Choose another username.");
                return;
            }

            username = requestedName;
            send("OK JOIN " + username);
            server.broadcast("EVENT " + username + " joined");
        }

        private void message(String text) {
            if (!requireJoined()) return;
            if (text.isEmpty()) {
                send("ERR Message cannot be empty.");
                return;
            }
            if (text.length() > 2000) {
                send("ERR Message exceeds the 2000-character limit.");
                return;
            }
            server.broadcast("MSG " + username + " " + text);
        }

        private boolean requireJoined() {
            if (username == null) {
                send("ERR Join first using JOIN username.");
                return false;
            }
            return true;
        }

        synchronized void send(String line) {
            if (writer != null && active) {
                writer.println(line);
                if (writer.checkError()) {
                    active = false;
                    closeSocket();
                }
            }
        }

        void closeFromServer() {
            send("INFO Server is shutting down.");
            active = false;
            closeSocket();
        }

        private void cleanup() {
            active = false;
            String departed = username;
            username = null;
            server.removeClient(departed, this);
            if (departed != null) {
                server.broadcast("EVENT " + departed + " left");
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

    // =============================== SWING CLIENT ===============================

    private static final class ChatWindow extends JFrame {
        private final JTextField hostField;
        private final JTextField portField;
        private final JTextField usernameField;
        private final JTextField messageField;
        private final JTextArea chatArea;
        private final JTextArea usersArea;
        private final JLabel statusLabel;

        private Socket socket;
        private BufferedReader reader;
        private PrintWriter writer;
        private volatile boolean connected;
        private volatile boolean joined;

        ChatWindow(String defaultHost, int defaultPort) {
            super("Multi-Client TCP Chat");
            setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            setSize(780, 540);
            setMinimumSize(new Dimension(640, 430));
            setLocationRelativeTo(null);

            hostField = new JTextField(defaultHost, 11);
            portField = new JTextField(String.valueOf(defaultPort), 5);
            usernameField = new JTextField(10);
            messageField = new JTextField();
            chatArea = new JTextArea();
            usersArea = new JTextArea();
            statusLabel = new JLabel("Disconnected");

            buildUI();
            updateControls();

            addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent event) {
                    disconnect();
                    dispose();
                }
            });
        }

        private void buildUI() {
            JPanel root = new JPanel(new BorderLayout(8, 8));
            root.setBorder(new EmptyBorder(10, 10, 10, 10));
            setContentPane(root);

            JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
            top.setBorder(BorderFactory.createTitledBorder("Server connection"));
            top.add(new JLabel("Host"));
            top.add(hostField);
            top.add(new JLabel("Port"));
            top.add(portField);
            top.add(new JLabel("Username"));
            top.add(usernameField);
            JButton joinButton = new JButton("Connect / Join");
            JButton quitButton = new JButton("Quit");
            top.add(joinButton);
            top.add(quitButton);
            root.add(top, BorderLayout.NORTH);

            chatArea.setEditable(false);
            chatArea.setLineWrap(true);
            chatArea.setWrapStyleWord(true);
            chatArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
            usersArea.setEditable(false);

            JScrollPane chatScroll = new JScrollPane(chatArea);
            chatScroll.setBorder(BorderFactory.createTitledBorder("Messages"));
            JScrollPane usersScroll = new JScrollPane(usersArea);
            usersScroll.setBorder(BorderFactory.createTitledBorder("Connected users"));
            usersScroll.setPreferredSize(new Dimension(165, 100));

            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                    chatScroll, usersScroll);
            split.setResizeWeight(0.78);
            root.add(split, BorderLayout.CENTER);

            JPanel bottom = new JPanel(new BorderLayout(6, 6));
            JPanel sendPanel = new JPanel(new BorderLayout(6, 0));
            sendPanel.add(messageField, BorderLayout.CENTER);
            JButton sendButton = new JButton("Send");
            sendPanel.add(sendButton, BorderLayout.EAST);
            bottom.add(sendPanel, BorderLayout.CENTER);
            bottom.add(statusLabel, BorderLayout.SOUTH);
            root.add(bottom, BorderLayout.SOUTH);

            joinButton.addActionListener(e -> connectAndJoin());
            quitButton.addActionListener(e -> disconnect());
            sendButton.addActionListener(e -> sendMessage());
            messageField.addActionListener(e -> sendMessage());
        }

        private void connectAndJoin() {
            if (connected) {
                JOptionPane.showMessageDialog(this, "You are already connected.");
                return;
            }

            String host = hostField.getText().trim();
            String name = usernameField.getText().trim();
            int port;
            try {
                port = Integer.parseInt(portField.getText().trim());
            } catch (NumberFormatException ex) {
                showError("Port must be a number.");
                return;
            }

            if (host.isEmpty()) {
                showError("Enter the server host.");
                return;
            }
            if (!validPort(port)) {
                showError("Port must be between 1 and 65535.");
                return;
            }
            if (!name.matches("[A-Za-z0-9_-]{3,20}")) {
                showError("Username must be 3-20 characters: letters, digits, _ or -.");
                return;
            }

            append("Connecting to " + host + ":" + port + "...");
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress(host, port), 5000);
                socket.setKeepAlive(true);
                socket.setTcpNoDelay(true);
                reader = new BufferedReader(new InputStreamReader(
                        socket.getInputStream(), StandardCharsets.UTF_8));
                writer = new PrintWriter(new OutputStreamWriter(
                        socket.getOutputStream(), StandardCharsets.UTF_8), true);

                connected = true;
                statusLabel.setText("Status: Connected; joining...");
                setConnectionFieldsEnabled(false);

                Thread readerThread = new Thread(this::readLoop, "chat-gui-reader");
                readerThread.setDaemon(true);
                readerThread.start();

                sendRaw("JOIN " + name);
            } catch (IOException ex) {
                append("Connection failed: " + ex.getMessage());
                closeConnection();
                showError("Could not connect: " + ex.getMessage());
            }
        }

        private void readLoop() {
            try {
                String line;
                while (connected && (line = reader.readLine()) != null) {
                    final String received = line;
                    SwingUtilities.invokeLater(() -> handleLine(received));
                }
                if (connected) {
                    SwingUtilities.invokeLater(() -> {
                        append("Server closed the connection.");
                        closeConnection();
                    });
                }
            } catch (IOException ex) {
                if (connected) {
                    SwingUtilities.invokeLater(() -> {
                        append("Connection lost: " + ex.getMessage());
                        closeConnection();
                    });
                }
            }
        }

        private void handleLine(String line) {
            if (line.startsWith("OK JOIN ")) {
                joined = true;
                statusLabel.setText("Status: Joined as " + line.substring(8));
                append("You joined the chat.");
                updateControls();
                sendRaw("USERS");
            } else if (line.startsWith("ERR ")) {
                append("[Error] " + line.substring(4));
                if (line.toLowerCase().contains("username already exists")) {
                    statusLabel.setText("Status: Username already taken.");
                }
            } else if (line.startsWith("MSG ")) {
                String payload = line.substring(4);
                int split = payload.indexOf(' ');
                if (split > 0) {
                    append(payload.substring(0, split) + ": " + payload.substring(split + 1));
                } else {
                    append(payload);
                }
            } else if (line.startsWith("USERS ")) {
                String list = line.substring(6);
                usersArea.setText(list.isEmpty() ? "(no users online)" : list.replace(",", "\n"));
            } else if (line.startsWith("EVENT ")) {
                append("[Notice] " + line.substring(6));
                sendRaw("USERS");
            } else if (line.startsWith("INFO ")) {
                append("[Info] " + line.substring(5));
            } else if ("BYE".equals(line)) {
                append("Server confirmed logout.");
                closeConnection();
            } else {
                append("[Server] " + line);
            }
        }

        private void sendMessage() {
            if (!connected || !joined) {
                showError("Connect and join before sending a message.");
                return;
            }
            String text = messageField.getText().trim();
            if (text.isEmpty()) return;
            if (text.length() > 2000) {
                showError("Message cannot exceed 2000 characters.");
                return;
            }
            sendRaw("MSG " + text);
            messageField.setText("");
        }

        private void sendRaw(String line) {
            PrintWriter current = writer;
            if (current != null && connected) {
                current.println(line);
                if (current.checkError()) {
                    append("Unable to send; connection may have been lost.");
                    closeConnection();
                }
            }
        }

        private void disconnect() {
            if (connected && writer != null) {
                writer.println("QUIT");
            }
            closeConnection();
        }

        private void closeConnection() {
            connected = false;
            joined = false;
            try {
                if (socket != null) socket.close();
            } catch (IOException ignored) {
            }
            try {
                if (reader != null) reader.close();
            } catch (IOException ignored) {
            }
            if (writer != null) writer.close();

            socket = null;
            reader = null;
            writer = null;
            usersArea.setText("");
            statusLabel.setText("Status: Disconnected");
            setConnectionFieldsEnabled(true);
            updateControls();
        }

        private void updateControls() {
            messageField.setEnabled(connected && joined);
        }

        private void setConnectionFieldsEnabled(boolean enabled) {
            hostField.setEnabled(enabled);
            portField.setEnabled(enabled);
            usernameField.setEnabled(enabled);
        }

        private void append(String text) {
            chatArea.append(text + "\n");
            chatArea.setCaretPosition(chatArea.getDocument().getLength());
        }

        private void showError(String text) {
            JOptionPane.showMessageDialog(this, text, "Multi-Client Chat",
                    JOptionPane.ERROR_MESSAGE);
        }
    }
}
