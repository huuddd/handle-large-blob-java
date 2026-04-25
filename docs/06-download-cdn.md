# Download & CDN

## Download Strategies

### Strategy 1: Direct Presigned URL

```
Client ──[GET /downloads/{id}]──► Server
                                    │
                                    ▼
                              Generate presigned URL
                                    │
                                    ▼
Client ◄──{downloadUrl: "https://minio/...?signature=..."}──
    │
    └──[GET presigned URL]──► MinIO
                                │
                                ▼
Client ◄──────[file bytes]──────
```

**Pros:**
- Simple
- Direct from origin
- Always fresh content

**Cons:**
- No caching
- Origin bandwidth for every request
- No geographic distribution

### Strategy 2: CDN URL

```
Client ──[GET /downloads/{id}/cdn]──► Server
                                        │
                                        ▼
                                  Build CDN URL
                                        │
                                        ▼
Client ◄──{cdnUrl: "https://cdn/uploads/..."}──
    │
    └──[GET CDN URL]──► Nginx CDN
                           │
                      ┌────┴────┐
                      │ Cached? │
                      └────┬────┘
                     Yes   │   No
                      │    │    │
                      ▼    │    ▼
              Return cache │  Fetch from MinIO
                      │    │    │
                      │    │    ▼
                      │    │  Cache response
                      │    │    │
                      └────┴────┘
                           │
Client ◄──────[file bytes]──
```

**Pros:**
- Caching reduces origin load
- Faster for repeated downloads
- Can add edge locations

**Cons:**
- Cache invalidation complexity
- Stale content possible
- Additional infrastructure

### Strategy 3: Server Redirect

```
Client ──[GET /downloads/{id}/redirect]──► Server
                                             │
                                             ▼
                                       302 Redirect
                                             │
Client ◄──[Location: cdn-url]────────────────
    │
    └──[Follow redirect]──► CDN ──► MinIO
```

**Pros:**
- Clean URL for users
- Server controls routing
- Can switch between CDN/direct

**Cons:**
- Extra round-trip
- Redirect may not work in all contexts

## CDN Configuration (Nginx)

### Caching

```nginx
proxy_cache_path /var/cache/nginx 
    levels=1:2 
    keys_zone=blob_cache:10m 
    max_size=1g 
    inactive=60m;

location /cdn/ {
    proxy_cache blob_cache;
    proxy_cache_valid 200 1h;        # Cache successful responses 1 hour
    proxy_cache_valid 404 1m;        # Cache 404s briefly
    proxy_cache_use_stale error timeout;  # Serve stale on origin failure
    proxy_cache_lock on;             # Prevent thundering herd
}
```

### Cache Key

```nginx
# Default: $scheme$proxy_host$request_uri
# For our case: just the object path
proxy_cache_key $uri;
```

### Cache Headers

```nginx
add_header X-Cache-Status $upstream_cache_status;
# Values: HIT, MISS, EXPIRED, STALE, UPDATING, REVALIDATED, BYPASS
```

## Range Requests (Resumable Downloads)

### HTTP Range Header

```http
GET /cdn/user123/file.pdf HTTP/1.1
Range: bytes=1000000-1999999

HTTP/1.1 206 Partial Content
Content-Range: bytes 1000000-1999999/5000000
Content-Length: 1000000
```

### Use Cases

1. **Resume interrupted download**
   ```
   Downloaded: 0-999999 (1MB)
   Connection lost
   Resume: Range: bytes=1000000-
   ```

2. **Video streaming (seek)**
   ```
   User seeks to 50%
   Player requests: Range: bytes=2500000-
   ```

3. **Parallel download**
   ```
   Thread 1: Range: bytes=0-999999
   Thread 2: Range: bytes=1000000-1999999
   Thread 3: Range: bytes=2000000-2999999
   ```

### Nginx Configuration

```nginx
location /cdn/ {
    proxy_set_header Range $http_range;
    proxy_set_header If-Range $http_if_range;
}
```

### MinIO Support

MinIO natively supports Range requests. No special configuration needed.

## CDN vs Direct: When to Use

| Scenario | Recommendation |
|----------|----------------|
| Public files, many downloads | CDN |
| Private files, single download | Direct presigned |
| Real-time/live content | Direct |
| Static assets (images, videos) | CDN |
| Large files (>1GB) | CDN with range support |
| Sensitive data | Direct with short expiry |

## Cache Invalidation

### Problem

```
1. User uploads file v1
2. CDN caches file v1
3. User updates to file v2
4. CDN still serves v1 (stale)
```

### Solutions

1. **Versioned URLs**
   ```
   /cdn/user123/file.pdf?v=2
   ```

2. **Cache-Control headers**
   ```nginx
   add_header Cache-Control "public, max-age=3600, must-revalidate";
   ```

3. **Purge API**
   ```bash
   curl -X PURGE http://cdn/path/to/file
   ```

4. **Short TTL + Stale-while-revalidate**
   ```nginx
   proxy_cache_valid 200 5m;
   proxy_cache_use_stale updating;
   ```

## Monitoring

### Metrics

```
# Cache hit ratio
cache_hits / (cache_hits + cache_misses)

# Origin bandwidth saved
(cache_hits * avg_file_size) / total_bandwidth

# P95 latency
# CDN: ~50ms (edge)
# Direct: ~200ms (origin)
```

### Nginx Status

```nginx
location /nginx_status {
    stub_status on;
    allow 127.0.0.1;
    deny all;
}
```

## Security Considerations

### CDN URL Security

CDN URLs are public (no signature). Options:

1. **Accept public access** for non-sensitive files
2. **Token-based auth** in CDN
   ```nginx
   location /cdn/ {
       secure_link $arg_token,$arg_expires;
       secure_link_md5 "$uri$arg_expires secret";
       if ($secure_link = "") { return 403; }
       if ($secure_link = "0") { return 410; }
   }
   ```
3. **IP restriction**
4. **Referer checking**

### Best Practice

- Use CDN for public/cached content
- Use presigned URLs for private/sensitive content
- Short expiry for presigned URLs (1 hour default)

## API Summary

| Endpoint | Method | Returns |
|----------|--------|---------|
| `/downloads/{id}` | GET | Both URLs |
| `/downloads/{id}/cdn` | GET | CDN URL only |
| `/downloads/{id}/redirect` | GET | 302 to CDN |
| `/downloads/{id}/direct` | GET | 302 to presigned |
