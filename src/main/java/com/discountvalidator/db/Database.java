package com.discountvalidator.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

/** Plain-JDBC connection factory + schema bootstrap. */
public final class Database {
    private final String url, user, password;
    private final int port;

    private Database(String url, String user, String password, int port) {
        this.url = url; this.user = user; this.password = password; this.port = port;
    }

    /** Creates a Database for explicit settings (used by tests). */
    public static Database of(String url, String user, String password, int port) {
        return new Database(url, user, password, port);
    }

    public static Database fromConfig() {
        Properties p = new Properties();
        try (InputStream in = Database.class.getResourceAsStream("/application.properties")) {
            if (in != null) p.load(in);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read application.properties", e);
        }
        return new Database(
                env("DB_URL", p.getProperty("db.url")),
                env("DB_USER", p.getProperty("db.user")),
                env("DB_PASSWORD", p.getProperty("db.password", "")),
                Integer.parseInt(env("SERVER_PORT", p.getProperty("server.port", "8080"))));
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return (v != null && !v.isBlank()) ? v : fallback;
    }

    public int serverPort() { return port; }

    public Connection get() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    /** Creates tables and inserts sample coupons (idempotent). */
    public void initialize() throws SQLException {
        try (Connection c = get(); Statement st = c.createStatement()) {
            for (String file : new String[]{"/schema.sql", "/seed.sql"}) {
                for (String sql : readStatements(file)) st.execute(sql);
            }
        }
    }

    private static java.util.List<String> readStatements(String resource) {
        try (InputStream in = Database.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException(resource + " not found on classpath");
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            java.util.List<String> out = new java.util.ArrayList<>();
            for (String part : text.split(";")) {
                String s = part.trim();
                if (!s.isEmpty()) out.add(s);
            }
            return out;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
