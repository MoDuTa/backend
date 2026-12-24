package ci;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HexFormat;
import org.flywaydb.core.Flyway;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/** Read the same PostgreSQL history that the previous service used in its integration tests. */
public final class HistoryObserver implements TestExecutionListener {
    @Override
    public void afterTestClass(TestContext test) throws Exception {
        if (!test.hasApplicationContext()) {
            return;
        }
        var context = test.getApplicationContext();
        for (var flyway : context.getBeansOfType(Flyway.class, false, false).values()) {
            var config = flyway.getConfiguration();
            try (var db = config.getDataSource().getConnection()) {
                db.setReadOnly(true);
                if (db.getMetaData().getDatabaseMajorVersion() != 16
                        || !"PostgreSQL".equals(db.getMetaData().getDatabaseProductName())
                        || !db.getSchema().equals(config.getDefaultSchema())
                        || !"flyway_schema_history".equals(config.getTable())) {
                    throw new IllegalStateException("Unexpected integration database");
                }
                var output = new StringBuilder();
                try (var query = db.createStatement();
                        var rows = query.executeQuery("""
                                SELECT version, type, script, checksum, success
                                FROM flyway_schema_history ORDER BY installed_rank
                                """)) {
                    while (rows.next()) {
                        String script = rows.getString("script");
                        if (!rows.getBoolean("success") || !"SQL".equals(rows.getString("type"))
                                || !script.matches("V[0-9_]+__[a-z0-9_]+\\.sql")) {
                            throw new IllegalStateException("Unexpected or unsuccessful Flyway migration");
                        }
                        output.append(db.getSchema()).append('\t').append(rows.getString("version"))
                                .append('\t').append(script).append('\t').append(rows.getString("checksum"))
                                .append('\t').append(resourceHash(script)).append('\n');
                    }
                }
                record(output.toString());
            }
        }
    }

    private static String resourceHash(String name) throws Exception {
        var loader = HistoryObserver.class.getClassLoader();
        var resources = Collections.list(loader.getResources("db/common/" + name));
        resources.addAll(Collections.list(loader.getResources("db/migration/" + name)));
        if (resources.size() != 1) {
            throw new IllegalStateException("Missing or ambiguous migration resource " + name);
        }
        try (var input = resources.getFirst().openStream()) {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.readAllBytes()));
        }
    }

    private static synchronized void record(String rows) throws Exception {
        Path report = Path.of(System.getProperty("compat.history"));
        if (!Files.exists(report)) {
            Files.writeString(report, rows, StandardOpenOption.CREATE_NEW);
        } else if (!Files.readString(report).equals(rows)) {
            throw new IllegalStateException("Inconsistent Flyway history across test contexts");
        }
    }
}
