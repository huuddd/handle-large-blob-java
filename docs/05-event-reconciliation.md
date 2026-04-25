# Event-Driven Architecture & Reconciliation

## The Consistency Problem

### Distributed System Reality

```
┌─────────┐         ┌─────────┐         ┌─────────┐
│ Client  │         │ Server  │         │  MinIO  │
└────┬────┘         └────┬────┘         └────┬────┘
     │                   │                   │
     │ Upload file       │                   │
     │───────────────────────────────────────►
     │                   │                   │
     │                   │                   │ ✓ Stored
     │                   │                   │
     │ 200 OK            │                   │
     │◄───────────────────────────────────────
     │                   │                   │
     │ POST /complete    │                   │
     │──────────[NETWORK FAILURE]            │
     │                   │                   │
     │                   │  File exists but  │
     │                   │  status = PENDING │
     │                   │                   │
```

**Problem**: File uploaded successfully but server doesn't know.

### Failure Scenarios

| Scenario | Client State | Server State | MinIO State |
|----------|--------------|--------------|-------------|
| Normal | Done | COMPLETED | Object exists |
| Client crash after upload | Unknown | PENDING | Object exists |
| Server crash during complete | Error | UPLOADING | Object exists |
| Webhook fails | Done | PENDING | Object exists |
| MinIO crash after upload | Done | COMPLETED | Object missing |

## Solution 1: Event-Driven Updates

### MinIO Webhook Notifications

```
MinIO ──[ObjectCreated event]──► Server
                                   │
                                   ▼
                            Update file status
```

**Configuration:**
```bash
# Set webhook endpoint
mc admin config set myminio notify_webhook:1 \
    endpoint="http://app:8081/api/v1/webhooks/minio"

# Subscribe to events
mc event add myminio/uploads arn:minio:sqs::1:webhook \
    --event put,delete
```

### Event Payload

```json
{
  "EventName": "s3:ObjectCreated:Put",
  "Records": [{
    "eventName": "s3:ObjectCreated:Put",
    "eventTime": "2024-01-01T12:00:00Z",
    "s3": {
      "bucket": {"name": "uploads"},
      "object": {
        "key": "user123/abc-def/file.pdf",
        "size": 1048576,
        "eTag": "d41d8cd98f00b204e9800998ecf8427e"
      }
    }
  }]
}
```

### Benefits

1. **Real-time**: Status updated immediately when object created
2. **Decoupled**: Client doesn't need to call /complete
3. **Reliable**: MinIO retries webhook on failure

### Limitations

1. **Webhook can fail**: Network issues, server down
2. **Order not guaranteed**: Events may arrive out of order
3. **At-least-once**: Same event may be delivered multiple times

## Solution 2: Reconciliation Job

### Why Reconciliation?

Events are **best-effort**, not guaranteed. Reconciliation is the **safety net**.

```
Every 5 minutes:
  1. Find files stuck in PENDING/UPLOADING for > 30 minutes
  2. Check if object exists in MinIO
  3. If exists → mark COMPLETED
  4. If not exists → mark FAILED, cleanup
```

### Implementation

```java
@Scheduled(cron = "0 */5 * * * *")
public void reconcileStaleUploads() {
    OffsetDateTime threshold = OffsetDateTime.now().minusMinutes(30);
    
    List<FileEntity> staleFiles = fileRepository.findStaleUploads(
        List.of(PENDING, UPLOADING),
        threshold
    );
    
    for (FileEntity file : staleFiles) {
        if (minioService.objectExists(file.getStorageKey())) {
            file.setStatus(COMPLETED);
        } else {
            abortAndCleanup(file);
        }
        fileRepository.save(file);
    }
}
```

### Index Optimization

```sql
CREATE INDEX idx_files_status_updated ON files(status, updated_at);
```

Query:
```sql
SELECT * FROM files 
WHERE status IN ('PENDING', 'UPLOADING') 
  AND updated_at < NOW() - INTERVAL '30 minutes';
```

Without index: Full table scan every 5 minutes
With index: Efficient range scan on relevant rows only

## Event + Reconciliation Pattern

### Two-Layer Consistency

```
Layer 1: Events (fast, best-effort)
┌─────────────────────────────────────────┐
│  MinIO event → Webhook → Update status  │
│  Latency: milliseconds                  │
│  Reliability: ~99%                      │
└─────────────────────────────────────────┘

Layer 2: Reconciliation (slow, guaranteed)
┌─────────────────────────────────────────┐
│  Scheduled job → Check MinIO → Fix gaps │
│  Latency: up to 5 minutes               │
│  Reliability: 100%                      │
└─────────────────────────────────────────┘
```

### Why Both?

| Approach | Latency | Reliability | Resource Usage |
|----------|---------|-------------|----------------|
| Events only | ms | ~99% | Low |
| Polling only | minutes | 100% | High |
| Events + Reconciliation | ms (99%), minutes (1%) | 100% | Low |

## Idempotency

### Problem: Duplicate Events

```
MinIO sends event → Server processes → Server crashes before ACK
MinIO retries event → Server processes again
```

### Solution: Idempotent Handlers

```java
private void updateFileStatus(FileEntity file, S3Object s3Object) {
    // Idempotent: already completed = no-op
    if (file.getStatus() == FileStatus.COMPLETED) {
        log.debug("File {} already completed, ignoring event", file.getFileId());
        return;
    }
    
    file.setStatus(FileStatus.COMPLETED);
    fileRepository.save(file);
}
```

### State Machine Enforcement

```
PENDING → UPLOADING → COMPLETED
    │         │           │
    └─────────┴───────────┴──► FAILED

Valid transitions only:
- PENDING → UPLOADING (initiate multipart)
- PENDING → COMPLETED (simple upload via event)
- UPLOADING → COMPLETED (multipart complete)
- Any → FAILED (error or timeout)
```

## Cleanup Strategies

### Orphaned Multipart Uploads

MinIO keeps incomplete multipart uploads until:
1. Explicitly aborted
2. Lifecycle policy deletes them (default: 7 days)

Our reconciliation job:
```java
if (file.getUploadId() != null) {
    minioClient.abortMultipartUpload(
        AbortMultipartUploadArgs.builder()
            .bucket(bucket)
            .object(file.getStorageKey())
            .uploadId(file.getUploadId())
            .build()
    );
    uploadPartRepository.deleteByFileId(file.getFileId());
}
```

### Orphaned Objects

Object exists in MinIO but no file record:
- Could be from failed server during record creation
- Reconciliation doesn't handle this (would need full bucket scan)
- Solution: MinIO lifecycle policy to delete old objects

## Monitoring

### Metrics to Track

```java
@Scheduled(cron = "0 */5 * * * *")
public void reconcileStaleUploads() {
    // ...
    
    meterRegistry.counter("reconciliation.files.aborted").increment(aborted);
    meterRegistry.counter("reconciliation.files.failed").increment(failed);
    meterRegistry.counter("reconciliation.files.verified").increment(verified);
}
```

### Alerts

- `reconciliation.files.aborted > 10/hour` → Clients abandoning uploads
- `reconciliation.files.verified > 0` → Webhooks failing
- `verification.files.missing > 0` → Data loss!

## Summary

| Component | Purpose | Frequency |
|-----------|---------|-----------|
| Webhook | Real-time status updates | Per event |
| Reconciliation | Fix inconsistencies | Every 5 min |
| Verification | Detect data loss | Every hour |
