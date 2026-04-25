# Large Blob Service

Upload/download large files (100MB - several GB) with multiple strategies.

## Features

- **Naive Upload** (Version A): Server proxy - anti-pattern for benchmarking
- **Direct Upload** (Version B): Presigned URL - client uploads directly to MinIO
- **Resumable Upload** (Version C): Multipart - resume from failure
- **Event-Driven** (Version D): Webhook + reconciliation for consistency
- **CDN Download** (Version E): Edge caching + range requests

## Quick Start

```bash
# Start all services
make up

# View logs
make logs

# Run benchmarks
make bench

# Stop and cleanup
make down
```

## Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                        Docker Network                        │
├─────────────────────────────────────────────────────────────┤
│                                                              │
│  ┌──────────┐    ┌──────────┐    ┌──────────┐               │
│  │ Postgres │    │  MinIO   │    │  Nginx   │               │
│  │  :5432   │    │  :9000   │    │  :8080   │               │
│  └────┬─────┘    └────┬─────┘    └────┬─────┘               │
│       │               │               │                      │
│       └───────┬───────┴───────┬───────┘                      │
│               │               │                              │
│         ┌─────┴─────┐   ┌─────┴─────┐                       │
│         │  Spring   │   │   CDN     │                       │
│         │   Boot    │   │  Cache    │                       │
│         │  :8081    │   │           │                       │
│         └───────────┘   └───────────┘                       │
│                                                              │
└─────────────────────────────────────────────────────────────┘
```

## API Endpoints

### Upload

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/v1/uploads/request` | POST | Request upload URL |
| `/api/v1/uploads/{id}/complete` | POST | Complete simple upload |
| `/api/v1/multipart/{id}/initiate` | POST | Start multipart upload |
| `/api/v1/multipart/{id}/parts` | POST | Record part completion |
| `/api/v1/multipart/{id}/status` | GET | Check upload progress |
| `/api/v1/multipart/{id}/resume` | GET | Get URLs for missing parts |
| `/api/v1/multipart/{id}/complete` | POST | Complete multipart upload |
| `/api/v1/multipart/{id}` | DELETE | Abort upload |

### Download

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/v1/downloads/{id}` | GET | Get download URLs |
| `/api/v1/downloads/{id}/cdn` | GET | Get CDN URL only |
| `/api/v1/downloads/{id}/redirect` | GET | Redirect to CDN |
| `/api/v1/downloads/{id}/direct` | GET | Redirect to presigned URL |

### Naive (Anti-pattern)

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/v1/naive/upload` | POST | Proxy upload (don't use in production) |
| `/api/v1/naive/download/{id}` | GET | Proxy download (don't use in production) |

## Usage Examples

### Simple Upload (< 100MB)

```bash
# 1. Request upload URL
curl -X POST http://localhost:8081/api/v1/uploads/request \
  -H "Content-Type: application/json" \
  -d '{"filename": "test.pdf", "sizeBytes": 1048576, "userId": "user1"}'

# Response: {"fileId": "...", "uploadUrl": "http://minio:9000/..."}

# 2. Upload directly to MinIO
curl -X PUT "<uploadUrl>" \
  -H "Content-Type: application/pdf" \
  --data-binary @test.pdf

# 3. Complete upload
curl -X POST http://localhost:8081/api/v1/uploads/<fileId>/complete
```

### Multipart Upload (>= 100MB)

```bash
# 1. Request upload (returns MULTIPART method)
curl -X POST http://localhost:8081/api/v1/uploads/request \
  -H "Content-Type: application/json" \
  -d '{"filename": "large.zip", "sizeBytes": 524288000, "userId": "user1"}'

# 2. Initiate multipart
curl -X POST http://localhost:8081/api/v1/multipart/<fileId>/initiate

# Response: {"uploadId": "...", "parts": [{"partNumber": 1, "uploadUrl": "..."}]}

# 3. Upload each part
curl -X PUT "<part1Url>" --data-binary @part1.bin
# Record ETag from response header
curl -X POST http://localhost:8081/api/v1/multipart/<fileId>/parts \
  -H "Content-Type: application/json" \
  -d '{"partNumber": 1, "etag": "<etag>"}'

# 4. Complete multipart
curl -X POST http://localhost:8081/api/v1/multipart/<fileId>/complete
```

### Download

```bash
# Get download URLs
curl http://localhost:8081/api/v1/downloads/<fileId>

# Response: {"downloadUrl": "...", "cdnUrl": "..."}

# Download via CDN
curl -O http://localhost:8080/cdn/<storageKey>

# Download with range request (resume)
curl -H "Range: bytes=1000000-" http://localhost:8080/cdn/<storageKey>
```

## Documentation

- [Setup](docs/00-setup.md) - Why MinIO and Nginx CDN
- [Schema Design](docs/01-schema-design.md) - Database design decisions
- [Why Proxy is Wrong](docs/02-why-proxy-is-wrong.md) - Naive upload problems
- [Presigned URL](docs/03-presigned-url.md) - How presigned URLs work
- [Multipart Resumable](docs/04-multipart-resumable.md) - Resume capability
- [Event Reconciliation](docs/05-event-reconciliation.md) - Consistency patterns
- [Download CDN](docs/06-download-cdn.md) - CDN and range requests
- [Report](docs/REPORT.md) - Technical report with 5 key questions

## Tech Stack

- Java 21
- Spring Boot 3.2
- PostgreSQL 15
- MinIO (S3-compatible)
- Nginx (CDN mock)
- Flyway (migrations)
- Micrometer + Prometheus (metrics)

## License

MIT
