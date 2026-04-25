package com.blobservice.job;

import com.blobservice.config.MinioConfig;
import com.blobservice.model.FileEntity;
import com.blobservice.model.FileStatus;
import com.blobservice.repository.FileRepository;
import com.blobservice.repository.UploadPartRepository;
import com.blobservice.service.MinioService;
import io.minio.AbortMultipartUploadArgs;
import io.minio.MinioClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Reconciliation Job
 * 
 * Handles edge cases where upload state becomes inconsistent:
 * 1. Client abandons upload without calling complete/abort
 * 2. Webhook fails to deliver
 * 3. Server crashes during upload processing
 * 
 * Runs periodically to:
 * - Mark stale PENDING/UPLOADING files as FAILED
 * - Abort orphaned multipart uploads in MinIO
 * - Verify COMPLETED files actually exist in MinIO
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ReconciliationJob {

    private final FileRepository fileRepository;
    private final UploadPartRepository uploadPartRepository;
    private final MinioClient minioClient;
    private final MinioConfig minioConfig;
    private final MinioService minioService;

    @Value("${upload.reconciliation.stale-threshold-minutes:30}")
    private int staleThresholdMinutes;

    @Scheduled(cron = "${upload.reconciliation.cron:0 */5 * * * *}")
    @Transactional
    public void reconcileStaleUploads() {
        log.info("Starting reconciliation job");

        OffsetDateTime threshold = OffsetDateTime.now().minusMinutes(staleThresholdMinutes);
        
        List<FileEntity> staleFiles = fileRepository.findStaleUploads(
                List.of(FileStatus.PENDING, FileStatus.UPLOADING),
                threshold
        );

        log.info("Found {} stale uploads to reconcile", staleFiles.size());

        int aborted = 0;
        int failed = 0;
        int verified = 0;

        for (FileEntity file : staleFiles) {
            try {
                reconcileFile(file);
                
                if (file.getStatus() == FileStatus.FAILED) {
                    if (file.getUploadId() != null) {
                        aborted++;
                    } else {
                        failed++;
                    }
                } else if (file.getStatus() == FileStatus.COMPLETED) {
                    verified++;
                }
                
            } catch (Exception e) {
                log.error("Failed to reconcile file: {}", file.getFileId(), e);
            }
        }

        log.info("Reconciliation complete: {} aborted, {} failed, {} verified", 
                aborted, failed, verified);
    }

    private void reconcileFile(FileEntity file) {
        log.debug("Reconciling file: {} (status: {}, uploadId: {})", 
                file.getFileId(), file.getStatus(), file.getUploadId());

        if (minioService.objectExists(file.getStorageKey())) {
            log.info("File {} exists in MinIO, marking as COMPLETED", file.getFileId());
            file.setStatus(FileStatus.COMPLETED);
            fileRepository.save(file);
            return;
        }

        if (file.getUploadId() != null) {
            abortMultipartUpload(file);
        } else {
            log.info("File {} not found in MinIO and no multipart, marking as FAILED", 
                    file.getFileId());
            file.setStatus(FileStatus.FAILED);
            fileRepository.save(file);
        }
    }

    private void abortMultipartUpload(FileEntity file) {
        try {
            minioClient.abortMultipartUpload(
                    AbortMultipartUploadArgs.builder()
                            .bucket(minioConfig.getBucket())
                            .object(file.getStorageKey())
                            .uploadId(file.getUploadId())
                            .build()
            );
            log.info("Aborted stale multipart upload for file: {}", file.getFileId());
            
        } catch (Exception e) {
            log.warn("Failed to abort multipart upload for file: {} (may already be aborted)", 
                    file.getFileId());
        }

        uploadPartRepository.deleteByFileId(file.getFileId());
        file.setStatus(FileStatus.FAILED);
        file.setUploadId(null);
        fileRepository.save(file);
    }

    @Scheduled(cron = "0 0 * * * *")
    @Transactional
    public void verifyCompletedFiles() {
        log.info("Starting completed files verification");

        List<FileEntity> completedFiles = fileRepository.findByStatus(FileStatus.COMPLETED);
        
        int verified = 0;
        int missing = 0;

        for (FileEntity file : completedFiles) {
            if (!minioService.objectExists(file.getStorageKey())) {
                log.warn("Completed file {} not found in MinIO, marking as FAILED", 
                        file.getFileId());
                file.setStatus(FileStatus.FAILED);
                fileRepository.save(file);
                missing++;
            } else {
                verified++;
            }
        }

        log.info("Verification complete: {} verified, {} missing", verified, missing);
    }
}
