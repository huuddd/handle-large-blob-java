# Multipart Resumable Upload

## The Problem with Simple Upload

```
5GB file upload at 99% → Network error → Start over from 0%
```

**Wasted**: 4.95GB bandwidth, user time, server resources

## Solution: Multipart Upload

Split file into parts, upload independently, resume from last successful part.

```
5GB file = 50 parts × 100MB each

Part 1  ████████████ ✓
Part 2  ████████████ ✓
Part 3  ████████████ ✓
...
Part 49 ████████████ ✓
Part 50 ████████ [FAIL]
        ↓
Resume: Only re-upload Part 50 (100MB instead of 5GB)
```

## S3 Multipart Upload Protocol

### Phase 1: Initiate

```
Client → Server: "I want to upload 5GB file"
Server → MinIO:  CreateMultipartUpload(bucket, key)
MinIO  → Server: uploadId = "abc123"
Server → Client: {uploadId, parts: [{partNumber: 1, url: "..."}, ...]}
```

### Phase 2: Upload Parts (Parallel)

```
Client → MinIO: PUT part1 (with uploadId + partNumber)
MinIO  → Client: ETag: "etag1"

Client → MinIO: PUT part2 (parallel)
MinIO  → Client: ETag: "etag2"

... (all parts can upload in parallel)
```

### Phase 3: Complete

```
Client → Server: "All parts uploaded"
Server → MinIO:  CompleteMultipartUpload(uploadId, [{part: 1, etag: "etag1"}, ...])
MinIO  → Server: Object assembled successfully
Server → Client: {status: COMPLETED, downloadUrl: "..."}
```

## Why Track Parts in Database?

### Option A: Query MinIO for parts (Bad)

```java
// Every status check = API call to MinIO
ListPartsResponse parts = minioClient.listParts(uploadId);
```

Problems:
- **Latency**: Network round-trip for every check
- **Rate limiting**: MinIO may throttle
- **Coupling**: App depends on MinIO availability for status

### Option B: Track in Database (Good)

```sql
-- Fast local query
SELECT part_number, etag FROM upload_parts WHERE file_id = ?;
```

Benefits:
- **Fast**: Local database query
- **Decoupled**: Status check doesn't need MinIO
- **Audit trail**: Know when each part was uploaded

## Resume Flow

### Client Reconnects After Failure

```
1. Client: GET /api/v1/multipart/{fileId}/status
   
   Response: {
     totalParts: 50,
     uploadedParts: 49,
     missingParts: [50],
     progressPercent: 98.0
   }

2. Client: GET /api/v1/multipart/{fileId}/resume
   
   Response: {
     parts: [
       {partNumber: 50, offset: 4900000000, size: 100000000, uploadUrl: "..."}
     ]
   }

3. Client: Upload only part 50

4. Client: POST /api/v1/multipart/{fileId}/complete
```

### Bandwidth Saved

| Scenario | Simple Upload | Multipart |
|----------|---------------|-----------|
| 5GB fail at 99% | 4.95GB wasted | 0 wasted |
| Resume | 5GB again | 100MB (1 part) |
| Total | 9.95GB | 5.1GB |

**Savings: 49% bandwidth**

## Part Size Considerations

### Too Small (1MB parts)

```
5GB file = 5000 parts
- 5000 presigned URLs to generate
- 5000 HTTP connections
- 5000 database records
- CompleteMultipartUpload with 5000 parts = slow
```

### Too Large (1GB parts)

```
5GB file = 5 parts
- Fail at 99% of part = lose 990MB
- Less parallelism benefit
```

### Sweet Spot: 100MB

```
5GB file = 50 parts
- Reasonable number of connections
- Good parallelism (50 parallel uploads)
- Fail at 99% of part = lose only 99MB
- S3 minimum part size: 5MB (except last part)
- S3 maximum parts: 10,000
```

## Parallel Upload Strategy

### Sequential (Slow)

```
Part 1 ████████████████████
                          Part 2 ████████████████████
                                                    Part 3 ...
```

### Parallel (Fast)

```
Part 1 ████████████████████
Part 2 ████████████████████
Part 3 ████████████████████
Part 4 ████████████████████
...
```

### Optimal Parallelism

```javascript
// Client-side: limit concurrent uploads
const CONCURRENT_UPLOADS = 4;  // Balance speed vs memory

async function uploadParts(parts) {
  const queue = [...parts];
  const workers = Array(CONCURRENT_UPLOADS).fill(null).map(async () => {
    while (queue.length > 0) {
      const part = queue.shift();
      await uploadPart(part);
    }
  });
  await Promise.all(workers);
}
```

## Error Handling

### Part Upload Fails

```
1. Client retries same part (presigned URL still valid)
2. If URL expired, get new URL from /resume endpoint
3. Continue with remaining parts
```

### Complete Fails

```
1. Check which parts are missing via /status
2. Upload missing parts
3. Retry complete
```

### Abort (User Cancels)

```
DELETE /api/v1/multipart/{fileId}

Server:
1. Call MinIO AbortMultipartUpload
2. Delete upload_parts records
3. Mark file as FAILED
```

## Cleanup: Stale Uploads

MinIO auto-deletes incomplete multipart uploads after 7 days (configurable).

But we also run reconciliation job:

```java
@Scheduled(cron = "0 */5 * * * *")  // Every 5 minutes
public void cleanupStaleUploads() {
    List<FileEntity> stale = fileRepository.findStaleUploads(
        List.of(PENDING, UPLOADING),
        OffsetDateTime.now().minusMinutes(30)
    );
    
    for (FileEntity file : stale) {
        abortMultipartUpload(file.getFileId());
    }
}
```

## API Summary

| Endpoint | Method | Purpose |
|----------|--------|---------|
| `/uploads/request` | POST | Create file record |
| `/multipart/{id}/initiate` | POST | Start multipart, get part URLs |
| `/multipart/{id}/parts` | POST | Record part completion |
| `/multipart/{id}/status` | GET | Check progress |
| `/multipart/{id}/resume` | GET | Get URLs for missing parts |
| `/multipart/{id}/complete` | POST | Assemble final object |
| `/multipart/{id}` | DELETE | Abort and cleanup |
