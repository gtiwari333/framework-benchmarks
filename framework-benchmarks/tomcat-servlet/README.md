# Embedded Tomcat + Servlets Portfolio

Market Replay Portfolio implemented as a plain Java Servlet application on
embedded Tomcat 11.0.30, HikariCP 7.1.0, PostgreSQL JDBC 42.7.15 and Jackson
3.1.8. It uses the shared PostgreSQL schema, seed formula, replay validation,
polling schedule and HTTP contract.

```sh
mvn -B -f framework-benchmarks/tomcat-servlet/pom.xml clean package
java -jar framework-benchmarks/tomcat-servlet/target/distribution/portfolio-tomcat-servlet.jar
```

Keep `portfolio-tomcat-servlet.jar` with its sibling `lib/` directory. The
application uses a fixed Hikari pool of four connections, `READ COMMITTED`
isolation and explicit transactions for edits and quote batches. Seeding
inserts rows one statement at a time in a single transaction, like the other
candidates. Tomcat runs with its default connector and thread settings. JSON is handled by Jackson 3 (records and Java time are built in).

Configuration: `SERVER_PORT` (8080), `MARKET_DB_URL`
(`jdbc:postgresql://127.0.0.1:15432/fb_baseline`), `MARKET_DB_USER` and
`MARKET_DB_PASSWORD` (both `fb_baseline`), `PORTFOLIO_SEED_USERS` (1000),
`MARKET_FIXTURE_URL` (`http://127.0.0.1:8090/quotes`), `MARKET_POLL_ENABLED`
(true), `MARKET_POLL_INTERVAL_MS` (60000) and
`MARKET_POLL_INITIAL_DELAY_MS` (0).

Operational endpoints:
- `/readyz`: seed marker and persisted market prices readiness.
- `/healthz`: live `SELECT 1` database probe through the Hikari pool.
- `/statlite/metrics`: StatLite `statlite-metrics/v1` JSON snapshot
  (`integration: "tomcat"`) with request, error, duration, uptime, heap and
  process CPU metrics.

Verify against the disposable PostgreSQL database with:

```sh
python3 framework-benchmarks/scripts/verify-postgres.py --tomcat-servlet \
  --output framework-benchmarks/evidence/tomcat-servlet-verify
```

The candidate is registered with the v3 suite as `tomcat-servlet`.
