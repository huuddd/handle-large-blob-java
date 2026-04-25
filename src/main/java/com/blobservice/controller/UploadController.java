package com.blobservice.controller;

import com.blobservice.dto.FileResponse;
import com.blobservice.dto.UploadRequest;
import com.blobservice.dto.UploadResponse;
import com.blobservice.service.UploadService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Direct Upload Controller (Version B)
 * 
 * This controller implements the correct approach for handling large file uploads:
 * 1. Client requests upload URL from server
 * 2. Server creates file record and generates presigned URL
 * 3. Client uploads directly to MinIO using presigned URL
 * 4. Client notifies server when upload is complete
 * 5. Server verifies upload and updates status
 * 
 * Benefits:
 * - Zero memory usage on server for file content
 * - No bandwidth bottleneck through server
 * - Client can retry failed uploads
 * - Scalable to many concurrent uploads
 */
@RestController
@RequestMapping("/api/v1/uploads")
@RequiredArgsConstructor
@Slf4j
public class UploadController {

    private final UploadService uploadService;

    /**
     * Request a new upload.
     * Returns presigned URL for direct upload to MinIO.
     * For files >= 100MB, returns MULTIPART method indicator.
     */
    @PostMapping("/request")
    public ResponseEntity<UploadResponse> requestUpload(@Valid @RequestBody UploadRequest request) {
        log.info("Upload request received: filename={}, size={}, user={}",
                request.getFilename(), request.getSizeBytes(), request.getUserId());

        UploadResponse response = uploadService.requestUpload(request);

        if ("MULTIPART".equals(response.getUploadMethod())) {
            log.info("File {} requires multipart upload, use /api/v1/multipart/* endpoints",
                    response.getFileId());
        }

        return ResponseEntity.ok(response);
    }

    /**
     * Complete an upload.
     * Called after client finishes uploading to MinIO.
     * Server verifies the upload exists and updates status.
     */
    @PostMapping("/{fileId}/complete")
    public ResponseEntity<FileResponse> completeUpload(@PathVariable UUID fileId) {
        log.info("Complete upload request for file: {}", fileId);

        FileResponse response = uploadService.completeUpload(fileId);
        return ResponseEntity.ok(response);
    }

    /**
     * Get file information and status.
     * Returns download URL if file is completed.
     */
    @GetMapping("/{fileId}")
    public ResponseEntity<FileResponse> getFile(@PathVariable UUID fileId) {
        FileResponse response = uploadService.getFile(fileId);
        return ResponseEntity.ok(response);
    }
}
