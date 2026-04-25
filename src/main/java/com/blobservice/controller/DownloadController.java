package com.blobservice.controller;

import com.blobservice.dto.DownloadResponse;
import com.blobservice.service.DownloadService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Download Controller (Version E)
 * 
 * Provides multiple download strategies:
 * 1. Direct presigned URL - Client downloads directly from MinIO
 * 2. CDN URL - Client downloads via Nginx CDN (cached)
 * 3. Redirect - Server redirects to appropriate URL
 * 
 * CDN Benefits:
 * - Edge caching reduces origin load
 * - Geographic distribution for global users
 * - DDoS protection
 * - Bandwidth cost optimization
 * 
 * Range Request Support:
 * - Both MinIO and Nginx support HTTP Range requests
 * - Enables resumable downloads
 * - Enables video streaming (seek)
 */
@RestController
@RequestMapping("/api/v1/downloads")
@RequiredArgsConstructor
@Slf4j
public class DownloadController {

    private final DownloadService downloadService;

    /**
     * Get download URLs for a file.
     * Returns both direct MinIO URL and CDN URL.
     */
    @GetMapping("/{fileId}")
    public ResponseEntity<DownloadResponse> getDownloadUrl(@PathVariable UUID fileId) {
        log.info("Download URL request for file: {}", fileId);
        DownloadResponse response = downloadService.getDownloadUrl(fileId);
        return ResponseEntity.ok(response);
    }

    /**
     * Get CDN URL only.
     * Use this for public/cached content.
     */
    @GetMapping("/{fileId}/cdn")
    public ResponseEntity<DownloadResponse> getCdnUrl(@PathVariable UUID fileId) {
        log.info("CDN URL request for file: {}", fileId);
        DownloadResponse response = downloadService.getCdnUrl(fileId);
        return ResponseEntity.ok(response);
    }

    /**
     * Redirect to CDN URL.
     * Browser will follow redirect and download from CDN.
     */
    @GetMapping("/{fileId}/redirect")
    public ResponseEntity<Void> redirectToDownload(@PathVariable UUID fileId) {
        log.info("Redirect download request for file: {}", fileId);
        DownloadResponse response = downloadService.getDownloadUrl(fileId);
        
        String redirectUrl = response.getCdnUrl() != null 
                ? response.getCdnUrl() 
                : response.getDownloadUrl();

        return ResponseEntity.status(302)
                .header(HttpHeaders.LOCATION, redirectUrl)
                .header(HttpHeaders.CONTENT_DISPOSITION, 
                        "attachment; filename=\"" + response.getFilename() + "\"")
                .build();
    }

    /**
     * Redirect to presigned URL (bypasses CDN).
     * Use when CDN cache needs to be bypassed.
     */
    @GetMapping("/{fileId}/direct")
    public ResponseEntity<Void> redirectToDirect(@PathVariable UUID fileId) {
        log.info("Direct download redirect for file: {}", fileId);
        DownloadResponse response = downloadService.getDownloadUrl(fileId);

        return ResponseEntity.status(302)
                .header(HttpHeaders.LOCATION, response.getDownloadUrl())
                .header(HttpHeaders.CONTENT_DISPOSITION, 
                        "attachment; filename=\"" + response.getFilename() + "\"")
                .build();
    }
}
