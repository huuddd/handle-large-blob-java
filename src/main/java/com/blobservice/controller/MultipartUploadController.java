package com.blobservice.controller;

import com.blobservice.dto.FileResponse;
import com.blobservice.dto.MultipartInitResponse;
import com.blobservice.dto.MultipartStatusResponse;
import com.blobservice.dto.PartCompleteRequest;
import com.blobservice.service.MultipartUploadService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Multipart Upload Controller (Version C - Resumable)
 * 
 * This controller implements resumable uploads using S3 multipart upload protocol:
 * 1. Client requests upload → Server creates file record
 * 2. Client initiates multipart → Server creates multipart session, returns part URLs
 * 3. Client uploads parts directly to MinIO (can be parallel)
 * 4. Client reports each part completion → Server records ETag
 * 5. Client requests completion → Server assembles parts in MinIO
 * 
 * Resume capability:
 * - If upload fails, client can get status to see which parts are missing
 * - Client can request new URLs for missing parts only
 * - No need to re-upload completed parts
 */
@RestController
@RequestMapping("/api/v1/multipart")
@RequiredArgsConstructor
@Slf4j
public class MultipartUploadController {

    private final MultipartUploadService multipartUploadService;

    /**
     * Initiate multipart upload.
     * Creates multipart session in MinIO and returns presigned URLs for all parts.
     * If multipart already initiated, returns URLs for resuming.
     */
    @PostMapping("/{fileId}/initiate")
    public ResponseEntity<MultipartInitResponse> initiateMultipart(@PathVariable UUID fileId) {
        log.info("Initiating multipart upload for file: {}", fileId);
        MultipartInitResponse response = multipartUploadService.initiateMultipart(fileId);
        return ResponseEntity.ok(response);
    }

    /**
     * Record part upload completion.
     * Called after client successfully uploads a part to MinIO.
     * Client must provide the ETag returned by MinIO.
     */
    @PostMapping("/{fileId}/parts")
    public ResponseEntity<Void> recordPartUpload(
            @PathVariable UUID fileId,
            @Valid @RequestBody PartCompleteRequest request
    ) {
        log.info("Recording part {} completion for file: {}", request.getPartNumber(), fileId);
        multipartUploadService.recordPartUpload(fileId, request);
        return ResponseEntity.ok().build();
    }

    /**
     * Get upload status.
     * Returns progress information including which parts are missing.
     * Use this to resume an interrupted upload.
     */
    @GetMapping("/{fileId}/status")
    public ResponseEntity<MultipartStatusResponse> getUploadStatus(@PathVariable UUID fileId) {
        MultipartStatusResponse response = multipartUploadService.getUploadStatus(fileId);
        return ResponseEntity.ok(response);
    }

    /**
     * Get URLs for missing parts only.
     * Use this to resume an interrupted upload without re-uploading completed parts.
     */
    @GetMapping("/{fileId}/resume")
    public ResponseEntity<MultipartInitResponse> getResumableUrls(@PathVariable UUID fileId) {
        log.info("Getting resumable URLs for file: {}", fileId);
        MultipartInitResponse response = multipartUploadService.getResumableUploadUrls(fileId);
        return ResponseEntity.ok(response);
    }

    /**
     * Complete multipart upload.
     * Assembles all parts into final object in MinIO.
     * Fails if any parts are missing.
     */
    @PostMapping("/{fileId}/complete")
    public ResponseEntity<FileResponse> completeMultipartUpload(@PathVariable UUID fileId) {
        log.info("Completing multipart upload for file: {}", fileId);
        FileResponse response = multipartUploadService.completeMultipartUpload(fileId);
        return ResponseEntity.ok(response);
    }

    /**
     * Abort multipart upload.
     * Cancels the upload and cleans up partial data in MinIO.
     */
    @DeleteMapping("/{fileId}")
    public ResponseEntity<Void> abortMultipartUpload(@PathVariable UUID fileId) {
        log.info("Aborting multipart upload for file: {}", fileId);
        multipartUploadService.abortMultipartUpload(fileId);
        return ResponseEntity.noContent().build();
    }
}
