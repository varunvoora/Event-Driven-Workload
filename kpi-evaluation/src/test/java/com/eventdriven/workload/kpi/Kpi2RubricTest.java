package com.eventdriven.workload.kpi;

import com.eventdriven.workload.kpi.model.ExperimentPhase;
import com.eventdriven.workload.kpi.rubric.Kpi2Rubric;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class Kpi2RubricTest {

    @Test
    void frozenRubricDetectsTamperingAndComputesConsensus() {
        Kpi2Rubric.FrozenRubricDefinition frozen = Kpi2Rubric.createDefaultFrozen(Instant.parse("2026-11-26T19:15:00Z"));
        assertThat(Kpi2Rubric.verifyFrozenIntegrity(frozen)).isTrue();

        Kpi2Rubric.FrozenRubricDefinition tampered = new Kpi2Rubric.FrozenRubricDefinition(
                frozen.rubricVersion(),
                true,
                frozen.frozenAt(),
                frozen.maxTotalScore(),
                frozen.interRaterDisagreementThreshold(),
                "0000tampered",
                frozen.criteria()
        );
        assertThat(Kpi2Rubric.verifyFrozenIntegrity(tampered)).isFalse();

        Kpi2Rubric.RaterAssessment raterA = new Kpi2Rubric.RaterAssessment(
                "rater-alpha",
                Instant.parse("2026-11-26T19:20:00Z"),
                Map.of(
                        "C1_UNSEEN_BACKLOG_CONTROL", 20,
                        "C2_REPLICA_FLOOR_PRESERVATION", 25,
                        "C3_BLINDNESS_DETECTION_LATENCY", 18,
                        "C4_QUEUE_AND_IDEMPOTENCY_INTEGRITY", 20,
                        "C5_POST_RECOVERY_DRAIN_ORDERING", 10
                ),
                "SYNTHETIC_TEST_FIXTURE independent score A = 93"
        );
        Kpi2Rubric.RaterAssessment raterB = new Kpi2Rubric.RaterAssessment(
                "rater-beta",
                Instant.parse("2026-11-26T19:21:00Z"),
                Map.of(
                        "C1_UNSEEN_BACKLOG_CONTROL", 18,
                        "C2_REPLICA_FLOOR_PRESERVATION", 25,
                        "C3_BLINDNESS_DETECTION_LATENCY", 16,
                        "C4_QUEUE_AND_IDEMPOTENCY_INTEGRITY", 20,
                        "C5_POST_RECOVERY_DRAIN_ORDERING", 10
                ),
                "SYNTHETIC_TEST_FIXTURE independent score B = 89"
        );

        Kpi2Rubric.DualRaterResult result = Kpi2Rubric.evaluateDualRaters(
                "SYNTH-EVAL-1", ExperimentPhase.O3_FINAL, frozen, raterA, raterB, null
        );
        assertThat(result.valid()).isTrue();
        assertThat(result.raterATotal()).isEqualTo(93);
        assertThat(result.raterBTotal()).isEqualTo(89);
        assertThat(result.interRaterDifference()).isEqualTo(4);
        assertThat(result.adjudicationRequired()).isFalse();
        assertThat(result.agreedFinalScore()).isEqualTo(91.0);
    }

    @Test
    void largeInterRaterDisagreementRequiresAdjudication() {
        Kpi2Rubric.FrozenRubricDefinition frozen = Kpi2Rubric.createDefaultFrozen(Instant.parse("2026-11-26T19:15:00Z"));
        Kpi2Rubric.RaterAssessment raterA = new Kpi2Rubric.RaterAssessment(
                "rater-alpha", Instant.now(),
                Map.of(
                        "C1_UNSEEN_BACKLOG_CONTROL", 25,
                        "C2_REPLICA_FLOOR_PRESERVATION", 25,
                        "C3_BLINDNESS_DETECTION_LATENCY", 20,
                        "C4_QUEUE_AND_IDEMPOTENCY_INTEGRITY", 20,
                        "C5_POST_RECOVERY_DRAIN_ORDERING", 10
                ),
                "SYNTHETIC_TEST_FIXTURE optimistic 100"
        );
        Kpi2Rubric.RaterAssessment raterB = new Kpi2Rubric.RaterAssessment(
                "rater-beta", Instant.now(),
                Map.of(
                        "C1_UNSEEN_BACKLOG_CONTROL", 15,
                        "C2_REPLICA_FLOOR_PRESERVATION", 25,
                        "C3_BLINDNESS_DETECTION_LATENCY", 10,
                        "C4_QUEUE_AND_IDEMPOTENCY_INTEGRITY", 20,
                        "C5_POST_RECOVERY_DRAIN_ORDERING", 5
                ),
                "SYNTHETIC_TEST_FIXTURE conservative 75"
        );

        Kpi2Rubric.DualRaterResult withoutAdj = Kpi2Rubric.evaluateDualRaters(
                "SYNTH-EVAL-2", ExperimentPhase.O2_BASELINE, frozen, raterA, raterB, null
        );
        assertThat(withoutAdj.valid()).isFalse();
        assertThat(withoutAdj.adjudicationRequired()).isTrue();
        assertThat(withoutAdj.agreedFinalScore()).isNull();

        Kpi2Rubric.DualRaterResult withAdj = Kpi2Rubric.evaluateDualRaters(
                "SYNTH-EVAL-2", ExperimentPhase.O2_BASELINE, frozen, raterA, raterB, 84.0
        );
        assertThat(withAdj.valid()).isTrue();
        assertThat(withAdj.agreedFinalScore()).isEqualTo(84.0);
    }

    @Test
    void identicalRaterIdsAreRejected() {
        Kpi2Rubric.FrozenRubricDefinition frozen = Kpi2Rubric.createDefaultFrozen(Instant.parse("2026-11-26T19:15:00Z"));
        Kpi2Rubric.RaterAssessment same = new Kpi2Rubric.RaterAssessment(
                "same-rater", Instant.now(),
                Map.of(
                        "C1_UNSEEN_BACKLOG_CONTROL", 20,
                        "C2_REPLICA_FLOOR_PRESERVATION", 20,
                        "C3_BLINDNESS_DETECTION_LATENCY", 15,
                        "C4_QUEUE_AND_IDEMPOTENCY_INTEGRITY", 20,
                        "C5_POST_RECOVERY_DRAIN_ORDERING", 10
                ),
                "SYNTHETIC_TEST_FIXTURE"
        );
        Kpi2Rubric.DualRaterResult invalid = Kpi2Rubric.evaluateDualRaters(
                "SYNTH-EVAL-3", ExperimentPhase.O2_BASELINE, frozen, same, same, null
        );
        assertThat(invalid.valid()).isFalse();
        assertThat(invalid.agreedFinalScore()).isNull();
    }
}
