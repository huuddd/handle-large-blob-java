package com.blobservice.service;

import com.blobservice.dto.FileResponse;
import com.blobservice.dto.UploadRequest;
import com.blobservice.dto.UploadResponse;
import com.blobservice.model.FileEntity;
import com.blobservice.model.FileStatus;
import com.blobservice.repository.FileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class UploadService {

    private final FileRepository fileRepository;
    private final MinioService minioService;

    @Value("${upload.multipart-threshold:104857600}")
    private long multipartThreshold;

    @Transactional
    public UploadResponse requestUpload(UploadRequest request) {
        String storageKey = generateStorageKey(request.getUserId(), request.getFilename());

        FileEntity fileEntity = FileEntity.builder()
                .userId(request.getUserId())
                .filename(request.getFilename())
                .sizeBytes(request.getSizeBytes())
                .contentType(request.getContentType())
                .storageKey(storageKey)
                .status(FileStatus.PENDING)
                .build();

        fileEntity = fileRepository.save(fileEntity);
        log.info("Created file record: {} for user: {}", fileEntity.getFileId(), request.getUserId());

        boolean useMultipart = request.getSizeBytes() >= multipartThreshold;

        if (useMultipart) {
            log.info("File {} exceeds multipart threshold ({}MB), use multipart upload API",
                    fileEntity.getFileId(), multipartThreshold / 1024 / 1024);
            return UploadResponse.builder()
                    .fileId(fileEntity.getFileId())
                    .filename(fileEntity.getFilename())
                    .sizeBytes(fileEntity.getSizeBytes())
                    .contentType(fileEntity.getContentType())
                    .status(fileEntity.getStatus())
                    .uploadMethod("MULTIPART")
                    .build();
        }

        String uploadUrl = minioService.generatePresignedPutUrl(storageKey, request.getContentType());
        String externalUrl = uploadUrl.replace(
                minioService.getExternalEndpoint().replace("http://", "").replace("https://", ""),
                "localhost:9000"
        );

        return UploadResponse.builder()
                .fileId(fileEntity.getFileId())
                .filename(fileEntity.getFilename())
                .sizeBytes(fileEntity.getSizeBytes())
                .contentType(fileEntity.getContentType())
                .status(fileEntity.getStatus())
                .uploadUrl(uploadUrl)
                .uploadMethod("PUT")
                .expiresIn((long) minioService.getPresignedUrlExpiry())
                .build();
    }

    @Transactional
    public FileResponse completeUpload(UUID fileId) {
        FileEntity fileEntity = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found: " + fileId));

        if (fileEntity.getStatus() == FileStatus.COMPLETED) {
            log.warn("File {} already completed", fileId);
            return toFileResponse(fileEntity);
        }

        if (!minioService.objectExists(fileEntity.getStorageKey())) {
            log.error("Object not found in MinIO for file: {}", fileId);
            throw new RuntimeException("Upload not found in storage. Please upload the file first.");
        }

        var stat = minioService.getObjectStat(fileEntity.getStorageKey());
        if (stat.size() != fileEntity.getSizeBytes()) {
            log.warn("Size mismatch for file {}: expected {}, got {}",
                    fileId, fileEntity.getSizeBytes(), stat.size());
        }

        fileEntity.setStatus(FileStatus.COMPLETED);
        fileEntity.setSizeBytes(stat.size());
        fileRepository.save(fileEntity);

        log.info("Completed upload for file: {}", fileId);
        return toFileResponse(fileEntity);
    }

    public FileResponse getFile(UUID fileId) {
        FileEntity fileEntity = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found: " + fileId));
        return toFileResponse(fileEntity);
    }

    private FileResponse toFileResponse(FileEntity entity) {
        String downloadUrl = null;
        if (entity.getStatus() == FileStatus.COMPLETED) {
            downloadUrl = minioService.generatePresignedGetUrl(entity.getStorageKey());
        }

        return FileResponse.builder()
                .fileId(entity.getFileId())
                .userId(entity.getUserId())
                .filename(entity.getFilename())
                .sizeBytes(entity.getSizeBytes())
                .contentType(entity.getContentType())
                .status(entity.getStatus())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .downloadUrl(downloadUrl)
                .build();
    }

    private String generateStorageKey(String userId, String filename) {
        return String.format("%s/%s/%s", userId, UUID.randomUUID(), filename);
    }
}
