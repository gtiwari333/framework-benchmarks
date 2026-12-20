# JDK HttpServer Portfolio

Market Replay Portfolio on the JDK's built-in `com.sun.net.httpserver.HttpServer`,
HikariCP 7.1.0, PostgreSQL JDBC 42.7.15 and Jackson 3.1.8. There is no
servlet container or web framework: one `HttpRoutes` handler serves every
path. The repositories, services, poller and seed logic are the same as in the
[Tomcat](../tomcat-servlet/README.md), [Jetty](../jetty-servlet/README.md) and
[Netty](../netty-http/README.md) candidates.

```sh
mvn -B -f framework-benchmarks/jdk-httpserver/pom.xml clean package
java -jar framework-benchmarks/jdk-httpserver/target/distribution/portfolio-jdk-httpserver.jar
```

Keep `portfolio-jdk-httpserver.jar` with its sibling `lib/` directory.

Threading: the server's dispatcher thread accepts connections and hands each
exchange to a platform thread pool that starts threads on demand, up to 200,
like the Tomcat, Jetty and Netty candidates' request pools. The application uses a fixed Hikari
pool of four connections, `READ COMMITTED` isolation and explicit transactions
for edits and quote batches. Seeding inserts rows one statement at a time in a
single transaction, like the other candidates.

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
  (`integration: "jdk-httpserver"`) with request, error, duration, uptime,
  heap and process CPU metrics. Scrapes are not counted.

Verify against the disposable PostgreSQL database with:

```sh
python3 framework-benchmarks/scripts/verify-postgres.py --jdk-httpserver \
  --output framework-benchmarks/evidence/jdk-httpserver-verify
```

The candidate is registered with the v3 suite as `jdk-httpserver`.
