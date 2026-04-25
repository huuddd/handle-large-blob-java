package com.blobservice.controller;

import com.blobservice.config.MinioConfig;
import com.blobservice.model.FileEntity;
import com.blobservice.model.FileStatus;
import com.blobservice.repository.FileRepository;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;
import java.util.UUID;

/**
 * ANTI-PATTERN: Naive Upload Controller
 * 
 * This controller demonstrates the WRONG way to handle large file uploads.
 * Server acts as a proxy, buffering entire file in memory before forwarding to MinIO.
 * 
 * Problems:
 * 1. Memory: 100 concurrent users × 5GB = 500GB RAM needed
 * 2. Timeout: HTTP connection may timeout before upload completes
 * 3. Bandwidth: Server becomes bottleneck (double bandwidth usage)
 * 4. No resume: If upload fails at 99%, must restart from 0%
 * 
 * This exists ONLY for benchmarking comparison with direct upload.
 */
@RestController
@RequestMapping("/api/v1/naive")
@RequiredArgsConstructor
@Slf4j
public class NaiveUploadController {

    private final MinioClient minioClient;
    private final MinioConfig minioConfig;
    private final FileRepository fileRepository;

    // ANTI-PATTERN: Server proxies entire file through memory
    // INTENTIONALLY WRONG: This is how NOT to do it
    @PostMapping("/upload")
    public ResponseEntity<Map<String, Object>> uploadFile(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "userId", defaultValue = "anonymous") String userId
    ) {
        log.warn("ANTI-PATTERN: Naive upload started - file will be buffered in server memory!");
        
        try {
            // INTENTIONALLY WRONG: Generate storage key
            String storageKey = String.format("%s/%s/%s", 
                    userId, 
                    UUID.randomUUID().toString(),
                    file.getOriginalFilename());

            // INTENTIONALLY WRONG: Create file record with PENDING status
            FileEntity fileEntity = FileEntity.builder()
                    .userId(userId)
                    .filename(file.getOriginalFilename())
                    .sizeBytes(file.getSize())
                    .contentType(file.getContentType() != null ? file.getContentType() : "application/octet-stream")
                    .storageKey(storageKey)
                    .status(FileStatus.UPLOADING)
                    .build();
            fileEntity = fileRepository.save(fileEntity);

            log.warn("ANTI-PATTERN: Buffering {} bytes in memory before sending to MinIO", file.getSize());

            // INTENTIONALLY WRONG: Server reads entire file into memory, then uploads to MinIO
            // This is the bottleneck - server bandwidth is used twice:
            // 1. Client → Server (upload)
            // 2. Server → MinIO (upload again)
            minioClient.putObject(
                    PutObjectArgs.builder()
                            .bucket(minioConfig.getBucket())
                            .object(storageKey)
                            .stream(file.getInputStream(), file.getSize(), -1)
                            .contentType(file.getContentType())
                            .build()
            );

            // INTENTIONALLY WRONG: Update status after proxy upload completes
            fileEntity.setStatus(FileStatus.COMPLETED);
            fileRepository.save(fileEntity);

            log.info("ANTI-PATTERN: Naive upload completed for file: {}", fileEntity.getFileId());

            return ResponseEntity.ok(Map.of(
                    "fileId", fileEntity.getFileId(),
                    "filename", fileEntity.getFilename(),
                    "size", fileEntity.getSizeBytes(),
                    "status", fileEntity.getStatus(),
                    "warning", "This upload method is inefficient. Use /api/v1/uploads for production."
            ));

        } catch (Exception e) {
            log.error("ANTI-PATTERN: Naive upload failed", e);
            return ResponseEntity.internalServerError().body(Map.of(
                    "error", e.getMessage(),
                    "hint", "This is expected for large files. Use direct upload instead."
            ));
        }
    }

    // ANTI-PATTERN: Server proxies download through memory too
    // INTENTIONALLY WRONG: Double bandwidth, memory pressure
    @GetMapping("/download/{fileId}")
    public ResponseEntity<byte[]> downloadFile(@PathVariable UUID fileId) {
        log.warn("ANTI-PATTERN: Naive download - entire file will be loaded into memory!");
        
        return fileRepository.findById(fileId)
                .map(file -> {
                    try {
                        // INTENTIONALLY WRONG: Load entire file into memory
                        var response = minioClient.getObject(
                                io.minio.GetObjectArgs.builder()
                                        .bucket(minioConfig.getBucket())
                                        .object(file.getStorageKey())
                                        .build()
                        );
                        
                        byte[] content = response.readAllBytes();
                        log.warn("ANTI-PATTERN: Loaded {} bytes into memory for download", content.length);
                        
                        return ResponseEntity.ok()
                                .header("Content-Disposition", "attachment; filename=\"" + file.getFilename() + "\"")
                                .header("Content-Type", file.getContentType())
                                .body(content);
                                
                    } catch (Exception e) {
                        log.error("ANTI-PATTERN: Naive download failed", e);
                        return ResponseEntity.internalServerError().<byte[]>body(null);
                    }
                })
                .orElse(ResponseEntity.notFound().build());
    }
}
