package filetransfer;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class FileTransferServer {
    private static final int DEFAULT_PORT = 5001;
    private static final long MAX_FILE_SIZE = 50L * 1024L * 1024L; // 50 MiB
    private static final int BUFFER_SIZE = 8192;
    private static final Path STORAGE_DIR = Paths.get("received-files").toAbsolutePath().normalize();

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;
        Files.createDirectories(STORAGE_DIR);

        ExecutorService pool = Executors.newCachedThreadPool();
        try (ServerSocket server = new ServerSocket(port)) {
            System.out.println("File server listening on port " + port);
            System.out.println("Saving files in: " + STORAGE_DIR);
            while (true) {
                Socket socket = server.accept();
                pool.submit(() -> handleClient(socket));
            }
        } finally {
            pool.shutdown();
        }
    }

    private static void handleClient(Socket socket) {
        Path tempFile = null;
        try (Socket client = socket;
             DataInputStream in = new DataInputStream(
                     new BufferedInputStream(client.getInputStream()));
             DataOutputStream out = new DataOutputStream(
                     new BufferedOutputStream(client.getOutputStream()))) {

            String fileName = in.readUTF();
            long fileSize = in.readLong();

            if (!isSafeFileName(fileName)) {
                sendResult(out, false, "Invalid filename.");
                return;
            }
            if (fileSize < 0 || fileSize > MAX_FILE_SIZE) {
                sendResult(out, false, "Invalid file size. Maximum allowed is 50 MiB.");
                return;
            }

            Path target = STORAGE_DIR.resolve(fileName).normalize();
            if (!target.getParent().equals(STORAGE_DIR)) {
                sendResult(out, false, "Invalid destination filename.");
                return;
            }
            if (Files.exists(target)) {
                sendResult(out, false, "A file with that name already exists.");
                return;
            }

            tempFile = Files.createTempFile(STORAGE_DIR, "upload-", ".part");
            long received = 0;
            byte[] buffer = new byte[BUFFER_SIZE];

            try (BufferedOutputStream fileOut =
                         new BufferedOutputStream(Files.newOutputStream(tempFile))) {
                while (received < fileSize) {
                    int wanted = (int) Math.min(buffer.length, fileSize - received);
                    int count = in.read(buffer, 0, wanted);
                    if (count == -1) {
                        throw new EOFException("Connection ended before the full file arrived.");
                    }
                    fileOut.write(buffer, 0, count);
                    received += count;

                    if (received == fileSize || received % (1024 * 1024) < count) {
                        System.out.printf("Receiving %s: %,d / %,d bytes%n",
                                fileName, received, fileSize);
                    }
                }
            }

            try {
                Files.move(tempFile, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tempFile, target);
            }
            tempFile = null;
            sendResult(out, true, "Stored " + fileName + " (" + received + " bytes).");
            System.out.println("Completed: " + target + " (" + received + " bytes)");
        } catch (EOFException ex) {
            System.err.println("Incomplete upload: " + ex.getMessage());
            sendErrorIfPossible(socket, "Upload incomplete: connection closed early.");
        } catch (IOException ex) {
            System.err.println("Client transfer error: " + ex.getMessage());
            sendErrorIfPossible(socket, "Transfer failed: " + ex.getMessage());
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ex) {
                    System.err.println("Could not remove temporary file: " + ex.getMessage());
                }
            }
        }
    }

    private static boolean isSafeFileName(String name) {
        if (name == null || name.trim().isEmpty() || name.equals(".") || name.equals("..")) {
            return false;
        }
        return !name.contains("/") && !name.contains("\\")
                && name.indexOf(':') < 0 && name.indexOf('\0') < 0
                && name.indexOf('\n') < 0 && name.indexOf('\r') < 0;
    }

    private static void sendResult(DataOutputStream out, boolean success, String message)
            throws IOException {
        out.writeBoolean(success);
        out.writeUTF(message);
        out.flush();
    }

    private static void sendErrorIfPossible(Socket socket, String message) {
        try {
            DataOutputStream out = new DataOutputStream(
                    new BufferedOutputStream(socket.getOutputStream()));
            sendResult(out, false, message);
        } catch (IOException ignored) {
            // The peer may already have disconnected.
        }
    }
}
