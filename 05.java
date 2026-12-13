
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.net.SocketTimeoutException;
import java.io.IOException;
import java.util.Scanner;

public class NetworkConnectionTester {

    public static void main(String[] args) {

        Scanner scanner = new Scanner(System.in);

        System.out.println("==================================");
        System.out.println("     JAVA NETWORK CONNECTION TESTER");
        System.out.println("==================================");

        try {
            // Accept hostname
            System.out.print("Enter hostname (e.g. google.com): ");
            String hostname = scanner.nextLine().trim();

            // Validate hostname
            if (hostname.isEmpty()) {
                System.out.println("Error: Hostname cannot be empty.");
                return;
            }

            // Accept port
            System.out.print("Enter port number (1-65535): ");
            String portInput = scanner.nextLine().trim();

            int port;

            try {
                port = Integer.parseInt(portInput);
            } catch (NumberFormatException e) {
                System.out.println("Error: Port must be a valid integer.");
                return;
            }

            // Validate port range
            if (port < 1 || port > 65535) {
                System.out.println("Error: Port must be between 1 and 65535.");
                return;
            }

            // Configurable connection timeout
            int timeout = 5000; // 5 seconds

            System.out.println("\nTesting network connection...");
            System.out.println("Hostname: " + hostname);
            System.out.println("Port: " + port);
            System.out.println("Timeout: " + timeout + " ms");

            // Resolve hostname
            InetAddress address;

            try {
                address = InetAddress.getByName(hostname);

                System.out.println("\n--- DNS Information ---");
                System.out.println("Resolved IP: " +
                        address.getHostAddress());

            } catch (UnknownHostException e) {
                System.out.println("DNS Resolution Failed!");
                System.err.println("[DEBUG] Unknown host: " + hostname);
                System.err.println("[DEBUG] " + e);
                return;
            }

            // Attempt TCP connection using try-with-resources
            try (Socket socket = new Socket()) {

                socket.connect(
                    new InetSocketAddress(address, port),
                    timeout
                );

                System.out.println("\nSUCCESS!");
                System.out.println("TCP connection established.");
                System.out.println("Host: " + hostname);
                System.out.println("IP: " +
                        address.getHostAddress());
                System.out.println("Port: " + port);

            } catch (SocketTimeoutException e) {

                System.out.println("\nCONNECTION TIMEOUT!");
                System.out.println("The server did not respond in time.");

                System.err.println("[DEBUG] Connection timed out.");
                System.err.println("[DEBUG] " + e);

            } catch (java.net.ConnectException e) {

                System.out.println("\nCONNECTION REFUSED!");
                System.out.println("The port may be closed or the server "
                        + "may not be accepting connections.");

                System.err.println("[DEBUG] " + e);

            } catch (IOException e) {

                System.out.println("\nNETWORK ERROR!");
                System.out.println("Unable to establish connection.");

                System.err.println("[DEBUG] IOException: " + e);
                e.printStackTrace(System.err);
            }

        } finally {
            scanner.close();
        }
    }
}
