package pvrlabs.marketreplay;

import static pvrlabs.marketreplay.Database.exists;
import static pvrlabs.marketreplay.Database.prepare;
import static pvrlabs.marketreplay.Database.update;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

final class PortfolioRepository {
    private final Database database;

    PortfolioRepository(Database database) {
        this.database = database;
    }

    boolean userExists(long userId) {
        return database.withConnection(connection ->
                exists(connection, "SELECT id FROM users WHERE id=?", userId));
    }

    // Caller must hold a transaction until the corresponding edit commits.
    boolean lockUser(Connection connection, long userId) throws SQLException {
        return exists(connection, "SELECT id FROM users WHERE id=? FOR UPDATE", userId);
    }

    List<PricedHolding> findHoldingsWithLatestPrices(long userId) {
        // One statement gives all holdings the same committed price snapshot.
        return database.withConnection(connection -> {
            try (PreparedStatement statement = prepare(connection, """
                    SELECT h.symbol, h.quantity, q.price FROM portfolio_holdings h
                    LEFT JOIN quote_samples q ON q.id=(SELECT MAX(s.id) FROM quote_samples s WHERE s.symbol=h.symbol)
                    WHERE h.user_id=? ORDER BY h.symbol
                    """, userId);
                    ResultSet rows = statement.executeQuery()) {
                List<PricedHolding> holdings = new ArrayList<>(3);
                while (rows.next()) {
                    holdings.add(new PricedHolding(rows.getString("symbol"),
                            rows.getBigDecimal("quantity"), rows.getBigDecimal("price")));
                }
                return holdings;
            }
        });
    }

    // Called after lockUser, so checking an absent holding and inserting it is safe.
    void saveHolding(Connection connection, long userId, String symbol, BigDecimal quantity)
            throws SQLException {
        int updated = update(connection,
                "UPDATE portfolio_holdings SET quantity=? WHERE user_id=? AND symbol=?", quantity, userId, symbol);
        // Some JDBC settings report changed rows rather than matched rows.
        if (updated == 0 && !exists(connection,
                "SELECT symbol FROM portfolio_holdings WHERE user_id=? AND symbol=?", userId, symbol)) {
            insertHolding(connection, userId, symbol, quantity);
        }
    }

    void deleteHolding(Connection connection, long userId, String symbol) throws SQLException {
        update(connection, "DELETE FROM portfolio_holdings WHERE user_id=? AND symbol=?", userId, symbol);
    }

    void insertHolding(Connection connection, long userId, String symbol, BigDecimal quantity)
            throws SQLException {
        update(connection, "INSERT INTO portfolio_holdings(user_id,symbol,quantity) VALUES (?,?,?)",
                userId, symbol, quantity);
    }

    void insertUser(Connection connection, long userId, String name) throws SQLException {
        update(connection, "INSERT INTO users(id,name) VALUES (?,?)", userId, name);
    }

    void insertSeedMarker(Connection connection, int userCount) throws SQLException {
        update(connection, "INSERT INTO portfolio_seed(id,user_count) VALUES (1,?)", userCount);
    }

    Optional<Integer> findSeedUserCount() {
        return database.withConnection(this::findSeedUserCount);
    }

    Optional<Integer> findSeedUserCount(Connection connection) throws SQLException {
        try (PreparedStatement statement = prepare(connection, "SELECT user_count FROM portfolio_seed WHERE id=1");
                ResultSet rows = statement.executeQuery()) {
            return rows.next() ? Optional.of(rows.getInt(1)) : Optional.empty();
        }
    }
}
