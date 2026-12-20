package pvrlabs.marketreplay;

import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

final class StatLiteMetrics {
    private final Instant startedAt = Instant.now();
    private final long startedNanos = System.nanoTime();
    private final OperatingSystemMXBean operatingSystem;
    private long previousCpuNanos;
    private long previousCpuWallNanos;
    private long requestsTotal;
    private long responses404;
    private long responses4xx;
    private long responses5xx;
    private double requestDurationSecondsTotal;

    StatLiteMetrics() {
        OperatingSystemMXBean bean = null;
        try {
            if (ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean os) {
                bean = os;
            }
        } catch (RuntimeException ignored) {
            // CPU usage is optional in the StatLite contract.
        }
        this.operatingSystem = bean;
        this.previousCpuNanos = processCpuNanos();
        this.previousCpuWallNanos = System.nanoTime();
    }

    synchronized void record(int status, long durationNanos) {
        requestsTotal++;
        if (status == 404) {
            responses404++;
        }
        if (status >= 400 && status < 500) {
            responses4xx++;
        }
        if (status >= 500 && status < 600) {
            responses5xx++;
        }
        if (durationNanos > 0) {
            requestDurationSecondsTotal += durationNanos / 1_000_000_000.0;
        }
    }

    synchronized Map<String, Object> snapshot() {
        long nowNanos = System.nanoTime();
        long cpuNanos = processCpuNanos();
        double processCpuUsage = 0.0;
        long elapsed = nowNanos - previousCpuWallNanos;
        if (elapsed > 0) {
            if (cpuNanos >= 0 && previousCpuNanos >= 0 && cpuNanos >= previousCpuNanos) {
                processCpuUsage = (cpuNanos - previousCpuNanos) / 1_000_000_000.0 / (elapsed / 1_000_000_000.0);
            }
            previousCpuNanos = cpuNanos;
            previousCpuWallNanos = nowNanos;
        }
        long heapUsed = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        double uptimeSeconds = (nowNanos - startedNanos) / 1_000_000_000.0;
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("requests_total", requestsTotal);
        metrics.put("responses_404_total", responses404);
        metrics.put("responses_4xx_total", responses4xx);
        metrics.put("responses_5xx_total", responses5xx);
        metrics.put("request_duration_seconds_total", requestDurationSecondsTotal);
        metrics.put("process_cpu_usage", processCpuUsage);
        metrics.put("runtime_heap_used_bytes", heapUsed);
        metrics.put("uptime_seconds", Math.max(0.0, uptimeSeconds));
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("schema", "statlite-metrics/v1");
        snapshot.put("integration", "jdk-httpserver");
        snapshot.put("status", "UP");
        snapshot.put("started_at", startedAt.toString());
        snapshot.put("metrics", metrics);
        return snapshot;
    }

    private long processCpuNanos() {
        if (operatingSystem == null) {
            return -1;
        }
        try {
            return operatingSystem.getProcessCpuTime();
        } catch (RuntimeException ignored) {
            return -1;
        }
    }
}
