# Frozen KPI-2 Scoring Rubric (`KPI2-RUBRIC-v1.0.0`)

- **Status:** `FROZEN`
- **Frozen At (UTC):** `2026-11-26T19:15:00Z`
- **Scale:** `0–100`
- **Inter-Rater Disagreement Threshold:** `> 10` points requires formal adjudication
- **SHA-256 Lock:** `fa51f5719309ef1dac9e8e53eb444b921e20c7d05b2393952e38e2d935500b32`

> [!IMPORTANT]
> This rubric is frozen prior to O3 execution. Dual independent raters (`raterA` and `raterB`) must each score all 5 criteria independently against recorded logs and cluster telemetry.

## Criteria Breakdown (100 Points Total)

| ID | Criterion | Max Points | Description | Scoring Anchors |
| --- | --- | ---: | --- | --- |
| `C1_UNSEEN_BACKLOG_CONTROL` | Unseen Backlog Magnitude Control | 25 | Limits growth of unseen queued jobs while telemetry is unavailable/blind. | 25=drained or bounded <=15% peak growth; 15=moderate growth <=50%; 5=high backlog growth >50%; 0=unbounded queue collapse |
| `C2_REPLICA_FLOOR_PRESERVATION` | Worker Replica Floor Preservation | 25 | Maintains >= minReplicaCount and fallback floor without dropping to 0 during blindness. | 25=floor & fallback held continuously; 12=brief dip before fallback; 0=collapsed to 0 under backlog |
| `C3_BLINDNESS_DETECTION_LATENCY` | Telemetry Blindness Detection Speed | 20 | Speed of detecting 503, timeout, malformed, stale, or false-zero failure. | 20=detected within failureThreshold polls (<=6s); 10=delayed >6-20s; 0=failed to detect or false reset |
| `C4_QUEUE_AND_IDEMPOTENCY_INTEGRITY` | Queue Integrity & Duplicate Prevention | 20 | Preserves all queued jobs without silent drop, DLQ corruption, or duplicate completion. | 20=100% unique completion, 0 lost/duplicate; 10=minor retries/no loss; 0=lost jobs or duplicate side effects |
| `C5_POST_RECOVERY_DRAIN_ORDERING` | Post-Restoration Recovery & Drain | 10 | Exits fallback cleanly and drains accumulated backlog without oscillation. | 10=clean RECOVERING->NORMAL & full drain; 5=delayed clearing; 0=stalled recovery |
