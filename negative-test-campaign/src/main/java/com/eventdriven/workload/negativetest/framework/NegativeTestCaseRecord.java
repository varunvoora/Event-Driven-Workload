package com.eventdriven.workload.negativetest.framework;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Immutable capture record satisfying all 12 mandatory fields for NT-1 through NT-5.
 */
public record NegativeTestCaseRecord(
        String testId,
        String testName,
        String environment,
        String configurationVersion,
        TestFixtureInfo fixture,
        Map<String, Object> preconditions,
        FaultInjectionInfo faultInjection,
        String expectedBehavior,
        String actualBehavior,
        QueueIntegrityResult queueIntegrity,
        JobUniquenessResult completedJobUniqueness,
        ReplicaVerificationResult workerReplicas,
        RecoveryResult recovery,
        boolean passed,
        String failureReason,
        Instant startedAt,
        Instant finishedAt,
        long durationMs,
        List<Map<String, Object>> measurements,
        List<String> logs
) {
    public record TestFixtureInfo(
            String fixtureId,
            String deterministicSeed,
            int batchSize,
            int targetQueuePerReplica,
            int minReplicas,
            int maxReplicas
    ) {
    }

    public record FaultInjectionInfo(
            String faultType,
            String target,
            Instant injectedAt,
            Map<String, Object> parameters
    ) {
    }

    public record QueueIntegrityResult(
            long initialQueueDepth,
            long submittedJobs,
            long finalQueueDepth,
            long dlqCount,
            long processedJobsInFixture,
            boolean intact,
            String details
    ) {
    }

    public record JobUniquenessResult(
            long uniqueCompletedJobs,
            long totalCompletedExecutions,
            long duplicateExecutions,
            boolean unique,
            String details
    ) {
    }

    public record ReplicaVerificationResult(
            int initialReplicas,
            int minObservedReplicas,
            int maxObservedReplicas,
            int finalReplicas,
            boolean neverCollapsedToZeroUnderLoad,
            String details
    ) {
    }

    public record RecoveryResult(
            boolean recovered,
            long recoveryDurationMs,
            String modeBeforeFault,
            String modeDuringFault,
            String modeAfterRecovery,
            boolean faultCleared,
            String details
    ) {
    }
}
