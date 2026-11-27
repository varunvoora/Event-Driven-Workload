# Workload Producer (`workload-producer`)

Java 21 + Spring Boot 3.5.6 REST service responsible for validating workload job requests, generating unique UUIDs, and pushing jobs onto the Redis list queue (`jobs`).

## Architecture

Layered package structure under `com.eventdriven.workload.producer`:
- `controller/` — `JobController`, `HealthController`
- `service/` — `WorkloadProducerService`
- `repository/` — `JobQueueRepository`, `RedisJobQueueRepository`
- `dto/` — Request/response records (`JobRequest`, `BatchJobRequest`, `JobSubmissionResponse`, `BatchJobSubmissionResponse`, `QueueStatsResponse`, `HealthResponse`, `ApiErrorResponse`)
- `exception/` — `GlobalExceptionHandler`, `RedisUnavailableException`, `InvalidJobRequestException`
- `config/` — `ProducerProperties`

## REST APIs

### 1. Submit Single Job
`POST /api/jobs` *(alias: `POST /jobs`)*

Request body (optional):
```json
{
  "jobType": "image-resize",
  "priority": 5,
  "payload": { "width": 1024 }
}
```
Validation rules: `jobType` max 64 chars, `priority` between `1` and `10`, `payload` max 50 entries.

Response (`201 Created`):
```json
{
  "jobId": "c8f2b9f0-31c5-42d1-a6fb-226c0c7b405a",
  "queueKey": "jobs",
  "queueDepth": 1,
  "submittedAt": "2026-11-25T19:00:00Z"
}
```

### 2. Submit Batch Jobs
`POST /api/jobs/batch` *(alias: `POST /jobs/bulk`)*

Request body:
```json
{
  "count": 25,
  "jobType": "batch-compute",
  "payload": { "source": "demo" }
}
```
Validation rules: `count` required, `1 <= count <= 1000`.

Response (`201 Created`):
```json
{
  "jobsCreated": 25,
  "jobIds": ["..."],
  "queueKey": "jobs",
  "queueDepth": 26,
  "submittedAt": "2026-11-25T19:00:01Z"
}
```

### 3. Queue Statistics
`GET /api/jobs/stats` *(alias: `GET /jobs/stats`)*

Response (`200 OK`):
```json
{
  "service": "workload-producer",
  "queueKey": "jobs",
  "totalJobsSubmitted": 26,
  "currentQueueDepth": 26,
  "redisStatus": "UP",
  "timestamp": "2026-11-25T19:00:02Z"
}
```

### 4. Service Health
`GET /health`

Returns `200 OK` when Redis responds to `PING`, or `503 Service Unavailable` when Redis is down. Actuator probes are also exposed at `/actuator/health/liveness` and `/actuator/health/readiness`.

## Error Handling

| HTTP Status | Trigger |
|---|---|
| `400 Bad Request` | Bean validation failure (`MethodArgumentNotValidException`), malformed JSON, or invalid batch size |
| `503 Service Unavailable` | Redis connection or command failure (`RedisUnavailableException`) |
| `500 Internal Server Error` | Unhandled server exception |

## Build, Test & Docker

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
mvn -pl workload-producer -am test
docker build -f workload-producer/Dockerfile -t event-driven-workload/workload-producer:1.0 .
```
