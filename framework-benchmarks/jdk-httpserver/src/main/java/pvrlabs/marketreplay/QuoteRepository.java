package pvrlabs.marketreplay;

import static pvrlabs.marketreplay.Database.prepare;
import static pvrlabs.marketreplay.Database.update;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

final class QuoteRepository {
    private static final String COLUMNS = "id, fetched_at, cycle, sample_index, market_time, symbol, price";
    private final Database database;

    QuoteRepository(Database database) {
        this.database = database;
    }

    void insert(Instant fetchedAt, QuoteBatch batch) {
        database.inTransaction(connection -> {
            for (FixtureQuote quote : batch.quotes()) {
                update(connection, "INSERT INTO quote_samples(fetched_at,cycle,sample_index,market_time,symbol,price) "
                                + "VALUES (?,?,?,?,?,?)",
                        Timestamp.from(fetchedAt), batch.cycle(), batch.sampleIndex(), batch.marketTime(),
                        quote.symbol(), quote.price());
            }
            return null;
        });
    }

    List<QuoteObservation> latest() {
        return query("SELECT " + COLUMNS + " FROM quote_samples WHERE id IN "
                + "(SELECT MAX(id) FROM quote_samples GROUP BY symbol) ORDER BY symbol");
    }

    List<QuoteObservation> history() {
        return query("SELECT " + COLUMNS + " FROM (SELECT " + COLUMNS
                + ", ROW_NUMBER() OVER (PARTITION BY symbol ORDER BY id DESC) AS position "
                + "FROM quote_samples) recent WHERE position <= 390 ORDER BY id");
    }

    boolean hasMarketPrices() {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = prepare(connection,
                    "SELECT COUNT(DISTINCT symbol) FROM quote_samples WHERE symbol IN ('AAPL','GOOG','NVDA')");
                    ResultSet rows = statement.executeQuery()) {
                return rows.next() && rows.getLong(1) == 3;
            }
        });
    }

    private List<QuoteObservation> query(String sql) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = prepare(connection, sql);
                    ResultSet rows = statement.executeQuery()) {
                List<QuoteObservation> observations = new ArrayList<>();
                while (rows.next()) {
                    observations.add(new QuoteObservation(
                            rows.getLong("id"),
                            rows.getTimestamp("fetched_at").toInstant(),
                            rows.getInt("cycle"),
                            rows.getInt("sample_index"),
                            rows.getString("market_time"),
                            rows.getString("symbol"),
                            rows.getBigDecimal("price")));
                }
                return observations;
            }
        });
    }
}
