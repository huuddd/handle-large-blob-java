# Presigned URL

## Cấu trúc Presigned URL

### Anatomy

```
https://minio:9000/uploads/user123/abc-def/file.pdf
  ?X-Amz-Algorithm=AWS4-HMAC-SHA256
  &X-Amz-Credential=minioadmin/20240101/us-east-1/s3/aws4_request
  &X-Amz-Date=20240101T120000Z
  &X-Amz-Expires=3600
  &X-Amz-SignedHeaders=host
  &X-Amz-Signature=abc123...
```

### Components

| Parameter | Purpose |
|-----------|---------|
| `X-Amz-Algorithm` | Signing algorithm (always AWS4-HMAC-SHA256) |
| `X-Amz-Credential` | Access key + date + region + service |
| `X-Amz-Date` | When signature was created |
| `X-Amz-Expires` | Seconds until URL expires |
| `X-Amz-SignedHeaders` | Which headers are included in signature |
| `X-Amz-Signature` | HMAC signature of request |

### How Signature Works

```
StringToSign = 
  Algorithm + "\n" +
  RequestDateTime + "\n" +
  CredentialScope + "\n" +
  HashedCanonicalRequest

Signature = HMAC-SHA256(SigningKey, StringToSign)

SigningKey = HMAC(HMAC(HMAC(HMAC(
  "AWS4" + SecretKey, 
  Date), 
  Region), 
  Service), 
  "aws4_request")
```

**Key insight**: Signature is derived from secret key, but secret key is NOT in URL.

### Security Properties

1. **Time-limited**: URL expires after `X-Amz-Expires` seconds
2. **Tamper-proof**: Any modification invalidates signature
3. **No secret exposure**: Secret key never leaves server
4. **Single-use (optional)**: Can add conditions for single use

## Tại sao Version B vẫn thiếu?

### The 99% Problem

```
Client ──────────────────────────────────► MinIO
         Upload 5GB file
         ├── 0%   ────────────────────────
         ├── 25%  ────────────────────────
         ├── 50%  ────────────────────────
         ├── 75%  ────────────────────────
         ├── 99%  ──────────── [NETWORK ERROR]
         │                          │
         │                          ▼
         │                    Connection lost!
         │
         └── Must restart from 0%
```

### Why Simple PUT Fails

HTTP PUT is atomic:
- Either entire file uploads successfully
- Or nothing is saved

```
PUT /uploads/file.pdf HTTP/1.1
Content-Length: 5368709120  (5GB)

[bytes 0-99%]
[connection lost]

→ MinIO discards partial upload
→ No way to resume
```

### Bytes Wasted Comparison

| Scenario | Naive Proxy | Direct Upload | Resumable |
|----------|-------------|---------------|-----------|
| 5GB file, fail at 99% | 4.95GB × 2 = 9.9GB | 4.95GB | ~50MB |
| 10 retries needed | 99GB wasted | 49.5GB wasted | ~500MB wasted |

### Network Reality

Real-world upload failure rates:
- Mobile 4G: 5-10% failure rate for large files
- Home WiFi: 2-5% failure rate
- Corporate: 1-2% failure rate

For 1000 users uploading 1GB files with 5% failure rate:
- Direct upload: 50 users × 1GB = **50GB wasted bandwidth**
- Resumable: 50 users × 10MB (1 part) = **500MB wasted**

## Version B Flow

```
┌─────────┐         ┌─────────┐         ┌─────────┐
│ Client  │         │ Server  │         │  MinIO  │
└────┬────┘         └────┬────┘         └────┬────┘
     │                   │                   │
     │ POST /request     │                   │
     │ {filename, size}  │                   │
     │──────────────────►│                   │
     │                   │                   │
     │                   │ Create file record│
     │                   │ Generate presigned│
     │                   │                   │
     │ {fileId, uploadUrl}                   │
     │◄──────────────────│                   │
     │                   │                   │
     │ PUT uploadUrl     │                   │
     │ [file bytes]      │                   │
     │───────────────────────────────────────►
     │                   │                   │
     │                   │                   │ Store object
     │                   │                   │
     │ 200 OK            │                   │
     │◄───────────────────────────────────────
     │                   │                   │
     │ POST /complete    │                   │
     │──────────────────►│                   │
     │                   │                   │
     │                   │ Verify object     │
     │                   │──────────────────►│
     │                   │                   │
     │                   │ Object exists     │
     │                   │◄──────────────────│
     │                   │                   │
     │                   │ Update status     │
     │                   │                   │
     │ {status: COMPLETED}                   │
     │◄──────────────────│                   │
     │                   │                   │
```

## When to Use Version B

✅ **Good for:**
- Files < 100MB
- Reliable network connections
- Non-critical uploads (can retry full file)

❌ **Not suitable for:**
- Files > 100MB
- Mobile/unreliable networks
- Critical uploads (must not lose progress)

## Code Example

```java
// Server: Generate presigned URL
@PostMapping("/request")
public UploadResponse requestUpload(UploadRequest request) {
    // 1. Create file record
    FileEntity file = createFileRecord(request);
    
    // 2. Generate presigned URL (valid for 1 hour)
    String url = minioClient.getPresignedObjectUrl(
        GetPresignedObjectUrlArgs.builder()
            .method(Method.PUT)
            .bucket("uploads")
            .object(file.getStorageKey())
            .expiry(3600, TimeUnit.SECONDS)
            .build()
    );
    
    return new UploadResponse(file.getId(), url);
}

// Client: Upload directly to MinIO
async function uploadFile(file, uploadUrl) {
    const response = await fetch(uploadUrl, {
        method: 'PUT',
        body: file,
        headers: {
            'Content-Type': file.type
        }
    });
    
    if (!response.ok) {
        throw new Error('Upload failed');
    }
}
```

## Next: Resumable Upload (Version C)

Version C solves the 99% problem with multipart upload:
- Split file into parts (e.g., 100MB each)
- Upload parts independently
- Resume from last successful part
- Complete upload by combining parts
