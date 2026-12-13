package studentmanagement;

import java.sql.SQLException;
import java.util.List;

public interface StudentRepository {
    boolean addStudent(String name, String email, String department)
            throws SQLException;
    Student findStudent(int id) throws SQLException;
    List<Student> listStudents() throws SQLException;
    boolean updateStudent(int id, String name, String email,
                          String department) throws SQLException;
    boolean deleteStudent(int id) throws SQLException;
}
