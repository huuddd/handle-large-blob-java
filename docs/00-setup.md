# Setup Documentation

## Tại sao cần MinIO?

### S3-Compatible Local Development

MinIO là object storage server tương thích hoàn toàn với Amazon S3 API. Điều này mang lại:

1. **Development parity**: Code chạy với MinIO local sẽ chạy y hệt với S3 production
2. **No cloud costs**: Không tốn tiền AWS khi develop/test
3. **Fast iteration**: Upload/download local nhanh hơn nhiều so với cloud
4. **Offline development**: Không cần internet

### Tại sao không dùng local filesystem?

| Aspect | Local FS | MinIO/S3 |
|--------|----------|----------|
| Presigned URLs | ❌ Không có | ✅ Native support |
| Multipart Upload | ❌ Phải tự implement | ✅ Built-in |
| Horizontal Scale | ❌ Single node | ✅ Distributed |
| CDN Integration | ❌ Phức tạp | ✅ Standard |

## Tại sao cần Nginx mock CDN?

### Production Reality

Trong production, file download thường đi qua CDN (CloudFront, Cloudflare, etc.) để:

1. **Edge caching**: File được cache gần user
2. **Bandwidth offload**: Origin server không bị overwhelm
3. **DDoS protection**: CDN absorb traffic spikes

### Mock CDN với Nginx

Nginx trong setup này simulate CDN behavior:

```
Client → Nginx (CDN mock) → MinIO (Origin)
              ↓
         proxy_cache (simulate edge cache)
```

**Cấu hình quan trọng:**

```nginx
proxy_cache blob_cache;
proxy_cache_valid 200 1h;           # Cache successful responses 1 hour
proxy_cache_use_stale error timeout; # Serve stale on origin failure
proxy_cache_lock on;                 # Prevent thundering herd
```

### Cache Headers

Nginx thêm headers để debug:
- `X-Cache-Status`: HIT/MISS/EXPIRED
- `X-Served-By`: nginx-cdn

## Architecture Overview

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

## Ports

| Service | Port | Purpose |
|---------|------|---------|
| PostgreSQL | 5432 | Database |
| MinIO API | 9000 | S3 API |
| MinIO Console | 9001 | Web UI |
| Nginx CDN | 8080 | CDN mock + API proxy |
| Spring Boot | 8081 | Application |

## Quick Start

```bash
make up      # Start all services
make logs    # View app logs
make seed    # Create test files
make bench   # Run benchmarks
make down    # Stop and clean
```
