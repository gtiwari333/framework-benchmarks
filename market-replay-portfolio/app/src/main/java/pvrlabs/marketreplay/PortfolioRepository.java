package pvrlabs.marketreplay;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class PortfolioRepository {
    private static final RowMapper<PricedHolding> HOLDING_MAPPER = new PortfolioHoldingRowMapper();
    private final JdbcClient jdbc;

    PortfolioRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // One statement resolves both user existence and holdings/prices atomically.
    Optional<List<PricedHolding>> findPortfolio(long userId) {
        List<PricedHolding> rows = jdbc.sql("""
                SELECT u.id AS user_id, h.symbol, h.quantity, q.price
                FROM users u
                LEFT JOIN portfolio_holdings h ON h.user_id = u.id
                LEFT JOIN quote_samples q ON q.id=(SELECT MAX(s.id) FROM quote_samples s WHERE s.symbol=h.symbol)
                WHERE u.id=? ORDER BY h.symbol
                """).param(userId).query(HOLDING_MAPPER).list();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(rows.stream().filter(holding -> holding.symbol() != null).toList());
    }

    // Single statement: lock the user row, delete on zero, otherwise upsert.
    // The row lock is held until the statement's implicit transaction completes.
    boolean setHolding(long userId, String symbol, BigDecimal quantity) {
        return jdbc.sql("""
                WITH locked AS (
                    SELECT id FROM users WHERE id=? FOR UPDATE
                ), changed AS (
                    DELETE FROM portfolio_holdings
                    WHERE user_id IN (SELECT id FROM locked)
                      AND symbol=?
                      AND CAST(? AS numeric)=0
                ), upserted AS (
                    INSERT INTO portfolio_holdings(user_id,symbol,quantity)
                    SELECT id, CAST(? AS varchar), CAST(? AS numeric)
                    FROM locked
                    WHERE CAST(? AS numeric)>0
                    ON CONFLICT (user_id,symbol) DO UPDATE SET quantity=EXCLUDED.quantity
                )
                SELECT COUNT(*) FROM locked
                """)
                .params(userId, symbol, quantity, symbol, quantity, quantity)
                .query(Long.class).single() == 1;
    }

    void insertHolding(long userId, String symbol, BigDecimal quantity) {
        jdbc.sql("INSERT INTO portfolio_holdings(user_id,symbol,quantity) VALUES (?,?,?)")
                .params(userId, symbol, quantity).update();
    }

    Optional<Integer> findSeedUserCount() {
        return jdbc.sql("SELECT user_count FROM portfolio_seed WHERE id=1").query(Integer.class).optional();
    }

    void insertSeedMarker(int userCount) {
        jdbc.sql("INSERT INTO portfolio_seed(id,user_count) VALUES (1,?)").param(userCount).update();
    }

    void insertUser(long userId, String name) {
        jdbc.sql("INSERT INTO users(id,name) VALUES (?,?)").params(userId, name).update();
    }
}
