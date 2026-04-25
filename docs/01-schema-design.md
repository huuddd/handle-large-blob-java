# Schema Design

## Tại sao tách `files` và `upload_parts`?

### Separation of Concerns

```
files table       = METADATA (what)
upload_parts table = PROGRESS TRACKING (how much done)
```

**Metadata** là thông tin về file:
- Ai upload? (`user_id`)
- Tên gì? (`filename`)
- Bao lớn? (`size_bytes`)
- Lưu ở đâu? (`storage_key`)

**Progress tracking** là trạng thái upload:
- Part nào đã upload xong?
- ETag của mỗi part (để verify integrity)

### Tại sao không gộp?

Nếu gộp vào 1 table với JSON column:
```sql
-- BAD: parts as JSON
files (
  file_id,
  parts JSONB  -- [{"part": 1, "etag": "abc"}, ...]
)
```

Vấn đề:
1. **Concurrent updates**: 2 parts upload cùng lúc → race condition khi update JSON
2. **Partial reads**: Phải đọc toàn bộ JSON để biết part nào còn thiếu
3. **No index**: Không query được "tìm files có part 5 bị thiếu"

Với table riêng:
```sql
-- GOOD: parts as separate table
INSERT INTO upload_parts (file_id, part_number, etag) VALUES (...)
-- Concurrent inserts không conflict
```

## Tại sao cần `upload_id`?

### MinIO/S3 Multipart Upload Protocol

```
1. Client → Server: "Tôi muốn upload file 500MB"
2. Server → MinIO: CreateMultipartUpload(bucket, key)
3. MinIO → Server: uploadId = "abc123"  ← SESSION ID
4. Server → Client: "OK, đây là uploadId và presigned URLs cho từng part"
5. Client → MinIO: PUT part 1, 2, 3... (parallel)
6. Client → Server: "Tôi upload xong rồi"
7. Server → MinIO: CompleteMultipartUpload(uploadId, parts[])
```

**uploadId** là session identifier:
- MinIO track các parts thuộc session nào
- Nếu không complete trong 7 ngày → MinIO auto-cleanup
- Cần uploadId để abort hoặc complete

### Tại sao lưu trong DB?

```sql
files.upload_id = "abc123"
```

1. **Reconciliation**: Job chạy định kỳ tìm uploads bị stuck
2. **Resume**: Client reconnect → server biết uploadId để tiếp tục
3. **Cleanup**: Khi fail → server gọi AbortMultipartUpload(uploadId)

## State Machine

```
                    ┌─────────────┐
                    │   PENDING   │
                    └──────┬──────┘
                           │ initiateUpload()
                           ▼
                    ┌─────────────┐
         ┌──────────│  UPLOADING  │──────────┐
         │          └──────┬──────┘          │
         │                 │                 │
         │ timeout/        │ completeUpload()│ error
         │ abort           │                 │
         ▼                 ▼                 ▼
   ┌──────────┐     ┌─────────────┐    ┌──────────┐
   │  FAILED  │     │  COMPLETED  │    │  FAILED  │
   └──────────┘     └─────────────┘    └──────────┘
```

### Transitions

| From | To | Trigger |
|------|-----|---------|
| PENDING | UPLOADING | Client bắt đầu upload part đầu tiên |
| UPLOADING | COMPLETED | Server verify tất cả parts + complete multipart |
| UPLOADING | FAILED | Timeout (30 phút không activity) hoặc explicit abort |
| PENDING | FAILED | Timeout (không bắt đầu upload) |

## Index `idx_files_status_updated`

```sql
CREATE INDEX idx_files_status_updated ON files(status, updated_at);
```

### Tại sao cần cho Reconciliation Job?

Job chạy mỗi 5 phút:
```sql
SELECT * FROM files 
WHERE status IN ('PENDING', 'UPLOADING') 
  AND updated_at < NOW() - INTERVAL '30 minutes';
```

Không có index → **Full table scan** mỗi 5 phút
Có index → **Index scan** chỉ đọc rows cần thiết

### Composite Index Order

`(status, updated_at)` không phải `(updated_at, status)` vì:
- Query filter `status IN (...)` trước
- Sau đó range scan `updated_at < threshold`

```
Index B-tree:
  PENDING
    └── 2024-01-01 10:00
    └── 2024-01-01 10:05
    └── 2024-01-01 10:10
  UPLOADING
    └── 2024-01-01 09:00  ← stale!
    └── 2024-01-01 10:30
  COMPLETED
    └── ...
```

Query chỉ scan nhánh PENDING và UPLOADING, skip COMPLETED/FAILED.

## Index `idx_files_storage_key`

```sql
CREATE INDEX idx_files_storage_key ON files(storage_key);
```

### Use Case: Webhook từ MinIO

Khi MinIO gửi event "object created":
```json
{
  "Key": "uploads/user123/abc-def-ghi/file.pdf"
}
```

Server cần lookup:
```sql
SELECT * FROM files WHERE storage_key = 'uploads/user123/abc-def-ghi/file.pdf';
```

Unique index đảm bảo O(1) lookup.
