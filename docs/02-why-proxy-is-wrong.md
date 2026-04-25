# Why Proxy Upload is Wrong

## The Naive Approach

```
Client ──[5GB]──► Server ──[5GB]──► MinIO
         ↑                  ↑
      Upload 1          Upload 2
      (slow)            (slow again)
```

Server nhận file từ client, buffer trong memory, rồi forward lên MinIO.

## Vấn đề 1: Memory Explosion

### Scenario
- 100 users upload đồng thời
- Mỗi file 5GB
- Server cần: **100 × 5GB = 500GB RAM**

### Reality
```java
// Spring Boot default: file > 1MB → temp file on disk
// Nhưng vẫn phải đọc vào memory để stream lên MinIO
byte[] content = file.getBytes();  // 5GB in heap!
```

**JVM Heap không scale được như vậy.**

### Symptoms
- `OutOfMemoryError: Java heap space`
- GC pause kéo dài (stop-the-world)
- Server unresponsive

## Vấn đề 2: Timeout

### HTTP Connection Timeout

```
Client ──────────────────────────────────► Server
         Upload 5GB @ 10MB/s = 500 seconds
```

Typical timeouts:
- Nginx: `proxy_read_timeout 60s`
- Load Balancer: 60-120s
- Client HTTP library: 30-60s

**5GB @ 10MB/s = 8.3 phút** → Connection timeout!

### Server Processing Timeout

```
Server nhận xong ──► Server upload lên MinIO
                     (thêm 8.3 phút nữa)
```

Client đã disconnect, server vẫn đang upload → **orphaned upload**.

## Vấn đề 3: Bandwidth Bottleneck

### Double Bandwidth Usage

```
Internet ──[5GB]──► Server ──[5GB]──► MinIO
                      │
                      ▼
              Server bandwidth = 2 × file size
```

Server với 1Gbps bandwidth:
- Lý thuyết: 125MB/s
- Thực tế với proxy: 62.5MB/s (vì upload + download cùng lúc)

### Server as Single Point of Failure

```
100 users × 5GB = 500GB traffic qua server
```

Server bandwidth bị saturate → **tất cả users bị slow**.

## Vấn đề 4: No Resume Capability

### Fail at 99%

```
Client ──[4.95GB uploaded]──► Server ──[crash]
                                │
                                ▼
                         Lost everything!
```

Với naive proxy:
- Upload fail ở 99% → **restart từ 0%**
- 4.95GB bandwidth wasted
- User frustration

### Comparison

| Approach | Fail at 99% | Bytes Wasted |
|----------|-------------|--------------|
| Naive Proxy | Restart from 0% | 4.95GB |
| Direct Upload | Restart from 0% | 4.95GB |
| Resumable | Resume from 99% | ~50MB (1 part) |

## The Right Way: Direct Upload

```
Client ──[presigned URL]──► MinIO (direct)
   │
   └── Server chỉ tạo URL, không proxy bytes
```

### Benefits

1. **Zero memory**: Server không buffer file
2. **No timeout**: Client upload trực tiếp, không qua server
3. **Full bandwidth**: MinIO bandwidth, không bị server bottleneck
4. **Scalable**: Server chỉ handle metadata, horizontal scale dễ

### Code Comparison

```java
// WRONG: Naive proxy
@PostMapping("/upload")
public void upload(@RequestParam MultipartFile file) {
    minioClient.putObject(file.getInputStream());  // Server proxies
}

// RIGHT: Direct upload
@PostMapping("/request-upload")
public String requestUpload() {
    return minioClient.getPresignedObjectUrl(...);  // Client uploads directly
}
```

## Benchmark Results (Expected)

| Metric | Naive Proxy | Direct Upload |
|--------|-------------|---------------|
| Memory per upload | ~file size | ~0 |
| Server bandwidth | 2× file size | ~0 |
| Max concurrent uploads | Limited by RAM | Limited by MinIO |
| Time to upload 1GB | 2× network time | 1× network time |

## When Naive Proxy is Acceptable

1. **Small files** (< 10MB): Memory impact minimal
2. **Low concurrency**: Few simultaneous uploads
3. **Virus scanning required**: Server must inspect content
4. **Content transformation**: Server must process before storage

**For large files (100MB+): NEVER use proxy upload.**
