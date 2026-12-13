package studentmanagement;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;

public class StudentServer {
    private static final int DEFAULT_PORT = 5000;
    private static final StudentRepository repository = new StudentDAO();

    public static void main(String[] args) {
        int port = DEFAULT_PORT;
        String configuredPort = System.getenv("SERVER_PORT");
        if (configuredPort != null && !configuredPort.trim().isEmpty()) {
            try {
                port = Integer.parseInt(configuredPort.trim());
                if (port < 1 || port > 65535) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException e) {
                System.err.println("SERVER_PORT must be between 1 and 65535.");
                return;
            }
        }

        try (ServerSocket serverSocket = new ServerSocket(port)) {
            System.out.println("Student server listening on port " + port);
            while (true) {
                final Socket client = serverSocket.accept();
                Thread worker = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        handleClient(client);
                    }
                });
                worker.start();
            }
        } catch (IOException e) {
            System.err.println("Server error: " + e.getMessage());
            e.printStackTrace(System.err);
        }
    }

    private static void handleClient(Socket socket) {
        try (Socket client = socket;
             BufferedReader in = new BufferedReader(new InputStreamReader(
                     client.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter out = new PrintWriter(client.getOutputStream(), true)) {

            String request;
            while ((request = in.readLine()) != null) {
                try {
                    processRequest(request, out);
                } catch (IllegalArgumentException e) {
                    sendError(out, "INVALID_REQUEST", e.getMessage());
                } catch (SQLException e) {
                    if ("23000".equals(e.getSQLState())) {
                        sendError(out, "CONSTRAINT_VIOLATION",
                                "Email already exists or a database constraint was violated.");
                    } else {
                        sendError(out, "DATABASE_ERROR",
                                "The database operation could not be completed.");
                    }
                    System.err.println("Database diagnostic: " + e);
                } catch (Exception e) {
                    sendError(out, "SERVER_ERROR", "An unexpected server error occurred.");
                    System.err.println("Server diagnostic: " + e);
                    e.printStackTrace(System.err);
                }
            }
        } catch (IOException e) {
            System.err.println("Client communication error: " + e.getMessage());
        }
    }

    private static void processRequest(String request, PrintWriter out)
            throws SQLException {
        if (request == null || request.length() > 2000) {
            throw new IllegalArgumentException("Request is empty or too long.");
        }

        String[] p = request.split("\\|", -1);
        String command = p[0].trim().toUpperCase();

        switch (command) {
            case "ADD":
                requireCount(p, 4);
                boolean added = repository.addStudent(
                        validateText(p[1], "Name", 100),
                        validateEmail(p[2]),
                        validateText(p[3], "Department", 100));
                sendOk(out, added ? "Student added successfully." : "Student was not added.");
                break;

            case "FIND":
                requireCount(p, 2);
                Student found = repository.findStudent(parseId(p[1]));
                if (found == null) {
                    sendError(out, "NOT_FOUND", "Student not found.");
                } else {
                    sendStudent(out, found);
                }
                break;

            case "LIST":
                requireCount(p, 1);
                List<Student> students = repository.listStudents();
                for (Student student : students) {
                    sendStudent(out, student);
                }
                out.println("END");
                break;

            case "UPDATE":
                requireCount(p, 5);
                boolean updated = repository.updateStudent(
                        parseId(p[1]),
                        validateText(p[2], "Name", 100),
                        validateEmail(p[3]),
                        validateText(p[4], "Department", 100));
                if (updated) {
                    sendOk(out, "Student updated successfully.");
                } else {
                    sendError(out, "NOT_FOUND", "Student ID does not exist.");
                }
                break;

            case "DELETE":
                requireCount(p, 2);
                boolean deleted = repository.deleteStudent(parseId(p[1]));
                if (deleted) {
                    sendOk(out, "Student deleted successfully.");
                } else {
                    sendError(out, "NOT_FOUND", "Student ID does not exist.");
                }
                break;

            default:
                sendError(out, "UNKNOWN_COMMAND", "Unsupported command.");
        }
    }

    private static void requireCount(String[] fields, int expected) {
        if (fields.length != expected) {
            throw new IllegalArgumentException("Incorrect number of command fields.");
        }
    }

    private static int parseId(String value) {
        try {
            int id = Integer.parseInt(value.trim());
            if (id <= 0) {
                throw new IllegalArgumentException("Student ID must be positive.");
            }
            return id;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Student ID must be a valid integer.");
        }
    }

    private static String validateText(String value, String label, int maxLength) {
        String result = value.trim();
        if (result.isEmpty() || result.length() > maxLength
                || result.indexOf('|') >= 0
                || result.indexOf('\n') >= 0
                || result.indexOf('\r') >= 0) {
            throw new IllegalArgumentException(
                    label + " must contain 1 to " + maxLength
                            + " characters and cannot contain | or line breaks.");
        }
        return result;
    }

    private static String validateEmail(String value) {
        String email = value.trim();
        if (email.length() > 150 || !email.matches(
                "^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) {
            throw new IllegalArgumentException("Please enter a valid email address.");
        }
        return email;
    }

    private static void sendOk(PrintWriter out, String message) {
        out.println("OK|" + message);
    }

    private static void sendError(PrintWriter out, String code, String message) {
        out.println("ERR|" + code + "|" + message);
    }

    private static void sendStudent(PrintWriter out, Student s) {
        out.println("STUDENT|" + s.getId() + "|" + s.getName() + "|"
                + s.getEmail() + "|" + s.getDepartment() + "|"
                + s.getCreatedAt());
    }
}
