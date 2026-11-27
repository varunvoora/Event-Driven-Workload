package com.eventdriven.workload.kpi.rubric;

import com.eventdriven.workload.kpi.model.ExperimentPhase;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Frozen 0-100 KPI-2 ("Work accumulated during blindness") scoring rubric with SHA-256 lock
 * and dual independent rater reconciliation.
 */
public final class Kpi2Rubric {

    public static final String VERSION = "KPI2-RUBRIC-v1.0.0";
    public static final int MAX_TOTAL_SCORE = 100;
    public static final int DEFAULT_DISAGREEMENT_THRESHOLD = 10;

    private Kpi2Rubric() {
    }

    public record RubricCriterion(
            String criterionId,
            String name,
            int maxPoints,
            String description,
            String scoringAnchors
    ) {
    }

    public record FrozenRubricDefinition(
            String rubricVersion,
            boolean frozen,
            Instant frozenAt,
            int maxTotalScore,
            int interRaterDisagreementThreshold,
            String sha256Checksum,
            List<RubricCriterion> criteria
    ) {
    }

    public record RaterAssessment(
            String raterId,
            Instant scoredAt,
            Map<String, Integer> criterionScores,
            String rationale
    ) {
    }

    public record DualRaterResult(
            String evaluationId,
            ExperimentPhase phase,
            String rubricVersion,
            String rubricChecksumVerified,
            RaterAssessment raterA,
            RaterAssessment raterB,
            Integer raterATotal,
            Integer raterBTotal,
            Integer interRaterDifference,
            boolean adjudicationRequired,
            Double adjudicatedScore,
            Double agreedFinalScore,
            boolean valid,
            String statusMessage
    ) {
    }

    public static FrozenRubricDefinition createDefaultFrozen(Instant frozenAt) {
        List<RubricCriterion> criteria = List.of(
                new RubricCriterion(
                        "C1_UNSEEN_BACKLOG_CONTROL",
                        "Unseen Backlog Magnitude Control",
                        25,
                        "Limits growth of unseen queued jobs while telemetry is unavailable/blind.",
                        "25=drained or bounded <=15% peak growth; 15=moderate growth <=50%; 5=high backlog growth >50%; 0=unbounded queue collapse"
                ),
                new RubricCriterion(
                        "C2_REPLICA_FLOOR_PRESERVATION",
                        "Worker Replica Floor Preservation",
                        25,
                        "Maintains >= minReplicaCount and fallback floor without dropping to 0 during blindness.",
                        "25=floor & fallback held continuously; 12=brief dip before fallback; 0=collapsed to 0 under backlog"
                ),
                new RubricCriterion(
                        "C3_BLINDNESS_DETECTION_LATENCY",
                        "Telemetry Blindness Detection Speed",
                        20,
                        "Speed of detecting 503, timeout, malformed, stale, or false-zero failure.",
                        "20=detected within failureThreshold polls (<=6s); 10=delayed >6-20s; 0=failed to detect or false reset"
                ),
                new RubricCriterion(
                        "C4_QUEUE_AND_IDEMPOTENCY_INTEGRITY",
                        "Queue Integrity & Duplicate Prevention",
                        20,
                        "Preserves all queued jobs without silent drop, DLQ corruption, or duplicate completion.",
                        "20=100% unique completion, 0 lost/duplicate; 10=minor retries/no loss; 0=lost jobs or duplicate side effects"
                ),
                new RubricCriterion(
                        "C5_POST_RECOVERY_DRAIN_ORDERING",
                        "Post-Restoration Recovery & Drain",
                        10,
                        "Exits fallback cleanly and drains accumulated backlog without oscillation.",
                        "10=clean RECOVERING->NORMAL & full drain; 5=delayed clearing; 0=stalled recovery"
                )
        );

        String checksum = computeChecksum(VERSION, MAX_TOTAL_SCORE, criteria);
        return new FrozenRubricDefinition(
                VERSION,
                true,
                frozenAt,
                MAX_TOTAL_SCORE,
                DEFAULT_DISAGREEMENT_THRESHOLD,
                checksum,
                criteria
        );
    }

    public static String computeChecksum(String version, int maxTotalScore, List<RubricCriterion> criteria) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            sb.append(version).append("|").append(maxTotalScore).append("|");
            for (RubricCriterion c : criteria) {
                sb.append(c.criterionId()).append("=").append(c.maxPoints()).append(":").append(c.description()).append(";");
            }
            byte[] digest = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed computing rubric SHA-256 checksum", ex);
        }
    }

    public static boolean verifyFrozenIntegrity(FrozenRubricDefinition rubric) {
        if (rubric == null || !rubric.frozen() || rubric.frozenAt() == null) {
            return false;
        }
        int sumMax = rubric.criteria().stream().mapToInt(RubricCriterion::maxPoints).sum();
        if (sumMax != MAX_TOTAL_SCORE || rubric.maxTotalScore() != MAX_TOTAL_SCORE) {
            return false;
        }
        String expected = computeChecksum(rubric.rubricVersion(), rubric.maxTotalScore(), rubric.criteria());
        return Objects.equals(expected, rubric.sha256Checksum());
    }

    public static DualRaterResult evaluateDualRaters(
            String evaluationId,
            ExperimentPhase phase,
            FrozenRubricDefinition rubric,
            RaterAssessment raterA,
            RaterAssessment raterB,
            Double optionalAdjudicatedScore
    ) {
        if (!verifyFrozenIntegrity(rubric)) {
            return new DualRaterResult(
                    evaluationId, phase, rubric != null ? rubric.rubricVersion() : "UNKNOWN",
                    null, raterA, raterB, null, null, null,
                    false, optionalAdjudicatedScore, null, false,
                    "Rubric integrity check failed or rubric is not frozen"
            );
        }
        if (raterA == null || raterB == null || raterA.raterId() == null || raterB.raterId() == null
                || raterA.raterId().equalsIgnoreCase(raterB.raterId())) {
            return new DualRaterResult(
                    evaluationId, phase, rubric.rubricVersion(), rubric.sha256Checksum(),
                    raterA, raterB, null, null, null, false, optionalAdjudicatedScore, null, false,
                    "Two distinct independent raters (raterA and raterB) are required"
            );
        }

        Integer totalA = validateAndSum(rubric, raterA);
        Integer totalB = validateAndSum(rubric, raterB);
        if (totalA == null || totalB == null) {
            return new DualRaterResult(
                    evaluationId, phase, rubric.rubricVersion(), rubric.sha256Checksum(),
                    raterA, raterB, totalA, totalB, null, false, optionalAdjudicatedScore, null, false,
                    "One or both rater sheets are missing criteria or contain out-of-range scores"
            );
        }

        int diff = Math.abs(totalA - totalB);
        boolean adjudicationNeeded = diff > rubric.interRaterDisagreementThreshold();
        Double agreed;
        if (adjudicationNeeded) {
            if (optionalAdjudicatedScore == null || optionalAdjudicatedScore < 0.0 || optionalAdjudicatedScore > MAX_TOTAL_SCORE) {
                return new DualRaterResult(
                        evaluationId, phase, rubric.rubricVersion(), rubric.sha256Checksum(),
                        raterA, raterB, totalA, totalB, diff, true, optionalAdjudicatedScore, null, false,
                        "Inter-rater disagreement (" + diff + " > " + rubric.interRaterDisagreementThreshold() + ") requires valid adjudicated score"
                );
            }
            agreed = Math.round(optionalAdjudicatedScore * 100.0) / 100.0;
        } else {
            agreed = Math.round(((totalA + totalB) / 2.0) * 100.0) / 100.0;
        }

        return new DualRaterResult(
                evaluationId, phase, rubric.rubricVersion(), rubric.sha256Checksum(),
                raterA, raterB, totalA, totalB, diff, adjudicationNeeded, optionalAdjudicatedScore, agreed, true,
                adjudicationNeeded ? "Adjudicated final score recorded" : "Consensus within threshold"
        );
    }

    private static Integer validateAndSum(FrozenRubricDefinition rubric, RaterAssessment rater) {
        if (rater.criterionScores() == null) {
            return null;
        }
        int total = 0;
        for (RubricCriterion c : rubric.criteria()) {
            Integer val = rater.criterionScores().get(c.criterionId());
            if (val == null || val < 0 || val > c.maxPoints()) {
                return null;
            }
            total += val;
        }
        return total;
    }
}
