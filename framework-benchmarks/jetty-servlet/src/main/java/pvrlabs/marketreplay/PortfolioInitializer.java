package pvrlabs.marketreplay;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.util.List;

final class PortfolioInitializer {
    private PortfolioInitializer() {}

    static void initialize(Database database, PortfolioRepository repository, int users) {
        if (users < 1 || users > 1_000_000) {
            throw new IllegalArgumentException("seed-users must be 1..1000000");
        }
        String schema = readSchema();
        database.inTransaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute(schema);
            }
            var previous = repository.findSeedUserCount(connection);
            if (previous.isPresent()) {
                if (previous.get() != users) {
                    throw new IllegalStateException("Seed count changed; reset the database explicitly");
                }
                return null;
            }
            // One initializer per database. The marker and all seeded rows commit together.
            // Rows are inserted one statement at a time, like every other candidate.
            repository.insertSeedMarker(connection, users);
            for (long id = 1; id <= users; id++) {
                repository.insertUser(connection, id, "User " + id);
                int ordinal = 0;
                for (String symbol : List.of("AAPL", "GOOG", "NVDA")) {
                    repository.insertHolding(connection, id, symbol,
                            BigDecimal.valueOf(1 + (id * 7 + ordinal++ * 11) % 100));
                }
            }
            return null;
        });
    }

    private static String readSchema() {
        try (InputStream input = PortfolioInitializer.class.getResourceAsStream("/schema-postgres.sql")) {
            if (input == null) {
                throw new IllegalStateException("Missing PostgreSQL schema");
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new IllegalStateException("Could not read PostgreSQL schema", error);
        }
    }
}
