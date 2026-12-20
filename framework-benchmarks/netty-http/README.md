# Plain Netty HTTP Portfolio

Market Replay Portfolio on plain Netty 4.2.22 (`HttpServerCodec` and
`HttpObjectAggregator`, NIO transport), HikariCP 7.1.0, PostgreSQL JDBC
42.7.15 and Jackson 3.1.8. There is no servlet API or web framework: a single
`HttpHandler` routes requests. The repositories, services, poller and seed
logic are the same as in the [Tomcat](../tomcat-servlet/README.md) and
[Jetty](../jetty-servlet/README.md) servlet candidates.

```sh
mvn -B -f framework-benchmarks/netty-http/pom.xml clean package
java -jar framework-benchmarks/netty-http/target/distribution/portfolio-netty-http.jar
```

Keep `portfolio-netty-http.jar` with its sibling `lib/` directory.

Threading: Netty's default event loop group (two threads per processor)
accepts connections, decodes requests and writes responses. JDBC blocks, so
every database-backed route runs on a worker pool that starts threads on
demand up to 200, mirroring the servlet containers' default request pools.
The application uses a fixed Hikari pool of four connections, `READ COMMITTED`
isolation and explicit transactions for edits and quote batches. Seeding
inserts rows one statement at a time in a single transaction, like the other
candidates.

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
  (`integration: "netty"`) with request, error, duration, uptime, heap and
  process CPU metrics. Scrapes are not counted.

Verify against the disposable PostgreSQL database with:

```sh
python3 framework-benchmarks/scripts/verify-postgres.py --netty-http \
  --output framework-benchmarks/evidence/netty-http-verify
```

The candidate is registered with the v3 suite as `netty-http`.
