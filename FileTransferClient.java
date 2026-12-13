package filetransfer;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public class FileTransferClient {
    private static final int DEFAULT_PORT = 5001;
    private static final int BUFFER_SIZE = 8192;

    public static void main(String[] args) {
        if (args.length < 2 || args.length > 3) {
            System.out.println("Usage: java filetransfer.FileTransferClient <host> <file-path> [port]");
            return;
        }

        String host = args[0];
        Path file = Paths.get(args[1]).toAbsolutePath().normalize();
        int port = args.length == 3 ? Integer.parseInt(args[2]) : DEFAULT_PORT;

        if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
            System.err.println("Error: file does not exist, is not regular, or cannot be read.");
            return;
        }

        try {
            long fileSize = Files.size(file);
            String fileName = file.getFileName().toString();

            try (Socket socket = new Socket(host, port);
                 DataOutputStream out = new DataOutputStream(
                         new BufferedOutputStream(socket.getOutputStream()));
                 DataInputStream in = new DataInputStream(
                         new BufferedInputStream(socket.getInputStream()));
                 BufferedInputStream fileIn = new BufferedInputStream(Files.newInputStream(file))) {

                out.writeUTF(fileName);
                out.writeLong(fileSize);
                out.flush();

                byte[] buffer = new byte[BUFFER_SIZE];
                long sent = 0;
                int count;

                while ((count = fileIn.read(buffer)) != -1) {
                    out.write(buffer, 0, count);
                    sent += count;
                    printProgress(sent, fileSize);
                }
                out.flush();

                boolean success = in.readBoolean();
                String message = in.readUTF();
                System.out.println();
                System.out.println((success ? "SUCCESS: " : "FAILED: ") + message);
            }
        } catch (IOException ex) {
            System.err.println("File transfer error: " + ex.getMessage());
        }
    }

    private static void printProgress(long transferred, long total) {
        int percent = total == 0 ? 100 : (int) ((transferred * 100) / total);
        System.out.printf("\rSent: %,d / %,d bytes (%d%%)", transferred, total, percent);
    }
}
