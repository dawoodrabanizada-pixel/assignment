package studentmanagement;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class StudentDAO implements StudentRepository {

    @Override
    public boolean addStudent(String name, String email, String department)
            throws SQLException {
        String sql = "INSERT INTO students (name, email, department) VALUES (?, ?, ?)";
        try (Connection con = DBConnection.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, name);
            ps.setString(2, email);
            ps.setString(3, department);
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public Student findStudent(int id) throws SQLException {
        String sql = "SELECT id, name, email, department, created_at FROM students WHERE id = ?";
        try (Connection con = DBConnection.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapStudent(rs);
                }
                return null;
            }
        }
    }

    @Override
    public List<Student> listStudents() throws SQLException {
        String sql = "SELECT id, name, email, department, created_at FROM students ORDER BY id";
        List<Student> students = new ArrayList<Student>();
        try (Connection con = DBConnection.getConnection();
             PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                students.add(mapStudent(rs));
            }
        }
        return students;
    }

    @Override
    public boolean updateStudent(int id, String name, String email,
                                 String department) throws SQLException {
        String sql = "UPDATE students SET name = ?, email = ?, department = ? WHERE id = ?";
        try (Connection con = DBConnection.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, name);
            ps.setString(2, email);
            ps.setString(3, department);
            ps.setInt(4, id);
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public boolean deleteStudent(int id) throws SQLException {
        String sql = "DELETE FROM students WHERE id = ?";
        try (Connection con = DBConnection.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, id);
            return ps.executeUpdate() == 1;
        }
    }

    private Student mapStudent(ResultSet rs) throws SQLException {
        return new Student(
                rs.getInt("id"),
                rs.getString("name"),
                rs.getString("email"),
                rs.getString("department"),
                rs.getTimestamp("created_at"));
    }
}
