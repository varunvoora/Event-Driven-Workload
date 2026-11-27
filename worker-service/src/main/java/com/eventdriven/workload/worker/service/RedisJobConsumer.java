package com.eventdriven.workload.worker.service;

import com.eventdriven.workload.core.model.WorkloadJob;
import com.eventdriven.workload.worker.config.WorkerProperties;
import com.eventdriven.workload.worker.dto.HealthResponse;
import com.eventdriven.workload.worker.dto.WorkerStatsResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class RedisJobConsumer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RedisJobConsumer.class);

    public enum JobOutcome {
        EMPTY_POLL,
        COMPLETED,
        DUPLICATE_SKIPPED,
        RETRIED,
        FAILED_DLQ
    }

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final WorkerProperties properties;
    private final JobProcessor jobProcessor;
    private final JobIdempotencyService idempotencyService;
    private final String workerId;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean redisConnected = new AtomicBoolean(false);
    private final AtomicInteger inFlightJobs = new AtomicInteger(0);
    private final AtomicLong completedJobs = new AtomicLong(0);
    private final AtomicLong failedJobs = new AtomicLong(0);
    private final AtomicLong retriedJobs = new AtomicLong(0);
    private final AtomicLong duplicatesSkipped = new AtomicLong(0);
    private final AtomicReference<String> lastJobId = new AtomicReference<>(null);

    private volatile ExecutorService processingExecutor;
    private volatile Semaphore concurrencyPermits;
    private volatile Thread pollerThread;

    @Autowired
    public RedisJobConsumer(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            WorkerProperties properties,
            JobProcessor jobProcessor,
            JobIdempotencyService idempotencyService
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.jobProcessor = jobProcessor;
        this.idempotencyService = idempotencyService;
        this.workerId = resolveWorkerId();
        initExecutor();
    }

    private void initExecutor() {
        int threads = Math.max(1, properties.getConcurrency());
        this.concurrencyPermits = new Semaphore(threads);
        this.processingExecutor = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "worker-async-exec");
            t.setDaemon(false);
            return t;
        });
    }

    @Override
    public synchronized void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        if (processingExecutor == null || processingExecutor.isShutdown()) {
            initExecutor();
        }
        Thread thread = new Thread(this::consumeLoop, "redis-job-poller");
        thread.setDaemon(false);
        this.pollerThread = thread;
        thread.start();
        log.info("event=worker_started workerId={} queueKey={} concurrency={} processingDelayMs={} jobTimeoutMs={} maxRetries={}",
                workerId, properties.getQueueKey(), properties.getConcurrency(),
                properties.getProcessingDelayMs(), properties.getJobTimeoutMs(), properties.getMaxRetries());
    }

    @Override
    public synchronized void stop() {
        running.set(false);
        Thread thread = this.pollerThread;
        if (thread != null) {
            try {
                thread.join(Math.max(1000L, properties.getPollTimeoutSeconds() * 1000L + 1000L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        ExecutorService exec = this.processingExecutor;
        if (exec != null) {
            exec.shutdown();
            try {
                if (!exec.awaitTermination(properties.getShutdownAwaitMs(), TimeUnit.MILLISECONDS)) {
                    exec.shutdownNow();
                }
            } catch (InterruptedException e) {
                exec.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        log.info("event=worker_stopped workerId={} completedJobs={} failedJobs={} retriedJobs={} duplicatesSkipped={}",
                workerId, completedJobs.get(), failedJobs.get(), retriedJobs.get(), duplicatesSkipped.get());
    }

    @Override
    public void stop(Runnable callback) {
        stop();
        callback.run();
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public boolean isAutoStartup() {
        return properties.isAutoStart();
    }

    private void consumeLoop() {
        long backoffMs = properties.getReconnectBackoffInitialMs();
        while (running.get()) {
            try {
                concurrencyPermits.acquire();
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }

            try {
                String raw = popNextRawJob();
                if (raw == null) {
                    concurrencyPermits.release();
                    backoffMs = properties.getReconnectBackoffInitialMs();
                    continue;
                }
                backoffMs = properties.getReconnectBackoffInitialMs();
                WorkloadJob job = parseOrCreateJob(raw);
                dispatchAsync(job).whenComplete((outcome, err) -> concurrencyPermits.release());
            } catch (Exception ex) {
                concurrencyPermits.release();
                redisConnected.set(false);
                if (!running.get()) {
                    break;
                }
                log.warn("event=redis_poll_error backoffMs={} error={}", backoffMs, ex.getMessage());
                sleepQuietly(backoffMs);
                backoffMs = Math.min(backoffMs * 2, properties.getReconnectBackoffMaxMs());
            }
        }
    }

    /**
     * Pops and asynchronously executes a single queued job with duplicate guard, timeout, and retry handling.
     */
    public CompletableFuture<JobOutcome> pollAndProcessAsync() {
        String raw = popNextRawJob();
        if (raw == null) {
            return CompletableFuture.completedFuture(JobOutcome.EMPTY_POLL);
        }
        WorkloadJob job = parseOrCreateJob(raw);
        return dispatchAsync(job);
    }

    /**
     * Synchronous convenience wrapper awaiting asynchronous job execution for deterministic tests.
     */
    public boolean pollAndProcessOnce() {
        JobOutcome outcome = pollAndProcessAsync().join();
        return outcome == JobOutcome.COMPLETED;
    }

    private String popNextRawJob() {
        String raw = redisTemplate.opsForList().leftPop(
                properties.getQueueKey(),
                Duration.ofSeconds(properties.getPollTimeoutSeconds())
        );
        redisConnected.set(true);
        return raw;
    }

    private CompletableFuture<JobOutcome> dispatchAsync(WorkloadJob job) {
        long leaseSeconds = Math.max(10L, (properties.getJobTimeoutMs() * 2L) / 1000L);
        if (!idempotencyService.tryClaimExecution(job.jobId(), workerId, leaseSeconds)) {
            duplicatesSkipped.incrementAndGet();
            try (MDC.MDCCloseable ignored = MDC.putCloseable("jobId", job.jobId())) {
                log.warn("event=duplicate_job_skipped attempt={} duplicatesSkipped={}",
                        job.attempt(), duplicatesSkipped.get());
            }
            return CompletableFuture.completedFuture(JobOutcome.DUPLICATE_SKIPPED);
        }

        inFlightJobs.incrementAndGet();
        return CompletableFuture.supplyAsync(() -> executeWithTimeoutAndRetry(job), processingExecutor)
                .whenComplete((outcome, err) -> inFlightJobs.decrementAndGet());
    }

    private JobOutcome executeWithTimeoutAndRetry(WorkloadJob job) {
        try (MDC.MDCCloseable ignored = MDC.putCloseable("jobId", job.jobId())) {
            log.info("event=job_processing_started attempt={} workerId={}", job.attempt(), workerId);

            ExecutorService timeoutRunner = Executors.newVirtualThreadPerTaskExecutor();
            try {
                var task = timeoutRunner.submit(() -> {
                    jobProcessor.process(job);
                    return null;
                });
                task.get(Math.max(50L, properties.getJobTimeoutMs()), TimeUnit.MILLISECONDS);

                if (!idempotencyService.markProcessedIfFirst(job.jobId(), workerId)) {
                    duplicatesSkipped.incrementAndGet();
                    log.warn("event=duplicate_completion_blocked attempt={} duplicatesSkipped={}",
                            job.attempt(), duplicatesSkipped.get());
                    return JobOutcome.DUPLICATE_SKIPPED;
                }
                long doneCount = completedJobs.incrementAndGet();
                lastJobId.set(job.jobId());
                log.info("event=job_completed attempt={} completedJobs={}", job.attempt(), doneCount);
                return JobOutcome.COMPLETED;
            } catch (TimeoutException te) {
                log.warn("event=job_timeout attempt={} timeoutMs={}", job.attempt(), properties.getJobTimeoutMs());
                return handleRetryOrDeadLetter(job, "Execution exceeded timeout " + properties.getJobTimeoutMs() + "ms");
            } catch (ExecutionException ee) {
                Throwable cause = ee.getCause() != null ? ee.getCause() : ee;
                log.warn("event=job_execution_error attempt={} error={}", job.attempt(), cause.getMessage());
                return handleRetryOrDeadLetter(job, cause.getMessage());
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                log.warn("event=job_interrupted attempt={}", job.attempt());
                return handleRetryOrDeadLetter(job, "Worker interrupted");
            } finally {
                timeoutRunner.shutdownNow();
            }
        }
    }

    private JobOutcome handleRetryOrDeadLetter(WorkloadJob job, String reason) {
        idempotencyService.releaseExecutionClaim(job.jobId());
        if (job.attempt() < Math.max(1, properties.getMaxRetries())) {
            WorkloadJob retryJob = new WorkloadJob(job.jobId(), job.createdAt(), job.payload(), job.attempt() + 1);
            try {
                redisTemplate.opsForList().rightPush(properties.getQueueKey(), objectMapper.writeValueAsString(retryJob));
                long retries = retriedJobs.incrementAndGet();
                log.warn("event=job_requeued_for_retry nextAttempt={} maxRetries={} retriedJobs={} reason={}",
                        retryJob.attempt(), properties.getMaxRetries(), retries, reason);
                return JobOutcome.RETRIED;
            } catch (Exception ex) {
                log.error("event=job_requeue_failed attempt={} error={}", job.attempt(), ex.getMessage());
            }
        }

        try {
            redisTemplate.opsForList().rightPush(properties.getDeadLetterQueueKey(), objectMapper.writeValueAsString(job));
        } catch (Exception dlqEx) {
            log.error("event=dlq_push_failed dlqKey={} error={}", properties.getDeadLetterQueueKey(), dlqEx.getMessage());
        }
        long failed = failedJobs.incrementAndGet();
        log.error("event=job_moved_to_dlq attempt={} failedJobs={} dlqKey={} reason={}",
                job.attempt(), failed, properties.getDeadLetterQueueKey(), reason);
        return JobOutcome.FAILED_DLQ;
    }

    private WorkloadJob parseOrCreateJob(String raw) {
        try {
            WorkloadJob parsed = objectMapper.readValue(raw, WorkloadJob.class);
            String id = (parsed.jobId() != null && !parsed.jobId().isBlank())
                    ? parsed.jobId()
                    : UUID.randomUUID().toString();
            Instant created = parsed.createdAt() != null ? parsed.createdAt() : Instant.now();
            return new WorkloadJob(id, created, parsed.payload(), parsed.attempt());
        } catch (Exception ex) {
            return new WorkloadJob(UUID.randomUUID().toString(), Instant.now(), Map.of("raw", raw), 1);
        }
    }

    public long readPendingQueueDepth() {
        try {
            Long size = redisTemplate.opsForList().size(properties.getQueueKey());
            redisConnected.set(true);
            return size != null ? size : 0L;
        } catch (Exception ex) {
            redisConnected.set(false);
            return -1L;
        }
    }

    public boolean pingRedis() {
        try {
            String pong = redisTemplate.execute((RedisCallback<String>) connection -> connection.ping());
            boolean up = "PONG".equalsIgnoreCase(pong);
            redisConnected.set(up);
            return up;
        } catch (Exception ex) {
            redisConnected.set(false);
            return false;
        }
    }

    public WorkerStatsResponse snapshot() {
        return new WorkerStatsResponse(
                workerId,
                properties.getQueueKey(),
                running.get(),
                redisConnected.get(),
                completedJobs.get(),
                readPendingQueueDepth(),
                failedJobs.get(),
                retriedJobs.get(),
                duplicatesSkipped.get(),
                inFlightJobs.get(),
                lastJobId.get(),
                properties.getProcessingDelayMs(),
                properties.getJobTimeoutMs(),
                properties.getMaxRetries(),
                Instant.now()
        );
    }

    public HealthResponse healthStatus() {
        boolean redisUp = pingRedis();
        long pending = redisUp ? readPendingQueueDepth() : -1L;
        return new HealthResponse(
                redisUp ? "UP" : "DEGRADED",
                "worker-service",
                workerId,
                redisUp ? "UP" : "DOWN",
                running.get(),
                completedJobs.get(),
                pending,
                failedJobs.get(),
                Instant.now()
        );
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private String resolveWorkerId() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            return "worker-" + UUID.randomUUID().toString().substring(0, 8);
        }
    }
}
