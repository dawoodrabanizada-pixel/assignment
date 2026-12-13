package studentmanagement;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

public class StudentClient {
    private static final String HOST = "localhost";
    private static final int PORT = 5000;

    public static void main(String[] args) {
        try (Socket socket = new Socket(HOST, PORT);
             BufferedReader in = new BufferedReader(new InputStreamReader(
                     socket.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter out = new PrintWriter(socket.getOutputStream(), true);
             Scanner scanner = new Scanner(System.in)) {

            System.out.println("Connected to Student Management Server.");

            while (true) {
                printMenu();
                System.out.print("Choose an option: ");
                String choice = scanner.nextLine().trim();
                String request;

                switch (choice) {
                    case "1":
                        request = "ADD|" + prompt(scanner, "Name: ")
                                + "|" + prompt(scanner, "Email: ")
                                + "|" + prompt(scanner, "Department: ");
                        break;
                    case "2":
                        request = "FIND|" + prompt(scanner, "Student ID: ");
                        break;
                    case "3":
                        request = "LIST";
                        break;
                    case "4":
                        request = "UPDATE|" + prompt(scanner, "Student ID: ")
                                + "|" + prompt(scanner, "New name: ")
                                + "|" + prompt(scanner, "New email: ")
                                + "|" + prompt(scanner, "New department: ");
                        break;
                    case "5":
                        request = "DELETE|" + prompt(scanner, "Student ID: ");
                        break;
                    case "0":
                        System.out.println("Goodbye.");
                        return;
                    default:
                        System.out.println("Invalid menu option.");
                        continue;
                }

                if (request.indexOf('\n') >= 0 || request.indexOf('\r') >= 0) {
                    System.out.println("Input cannot contain line breaks.");
                    continue;
                }

                out.println(request);
                if (out.checkError()) {
                    System.out.println("Could not send request to server.");
                    return;
                }

                if ("LIST".equals(request)) {
                    String response;
                    while ((response = in.readLine()) != null && !"END".equals(response)) {
                        displayResponse(response);
                    }
                    if (response == null) {
                        System.out.println("Server disconnected.");
                        return;
                    }
                    System.out.println("End of student list.");
                } else {
                    String response = in.readLine();
                    if (response == null) {
                        System.out.println("Server disconnected.");
                        return;
                    }
                    displayResponse(response);
                }
            }
        } catch (IOException e) {
            System.out.println("Connection failed: " + e.getMessage());
            System.out.println("Check that the server is running and the host/port are correct.");
        }
    }

    private static String prompt(Scanner scanner, String label) {
        System.out.print(label);
        return scanner.nextLine().trim();
    }

    private static void printMenu() {
        System.out.println();
        System.out.println("===== STUDENT MANAGEMENT =====");
        System.out.println("1. Add student");
        System.out.println("2. Find student");
        System.out.println("3. List students");
        System.out.println("4. Update student");
        System.out.println("5. Delete student");
        System.out.println("0. Exit");
    }

    private static void displayResponse(String response) {
        String[] p = response.split("\\|", -1);
        if ("OK".equals(p[0]) && p.length >= 2) {
            System.out.println("[SUCCESS] " + p[1]);
        } else if ("ERR".equals(p[0]) && p.length >= 3) {
            System.out.println("[ERROR: " + p[1] + "] " + p[2]);
        } else if ("STUDENT".equals(p[0]) && p.length >= 6) {
            System.out.println("Student ID: " + p[1]);
            System.out.println("Name: " + p[2]);
            System.out.println("Email: " + p[3]);
            System.out.println("Department: " + p[4]);
            System.out.println("Created at: " + p[5]);
            System.out.println("------------------------------");
        } else {
            System.out.println("Server: " + response);
        }
    }
}
