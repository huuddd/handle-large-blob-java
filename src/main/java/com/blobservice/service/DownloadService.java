package com.blobservice.service;

import com.blobservice.dto.DownloadResponse;
import com.blobservice.model.FileEntity;
import com.blobservice.model.FileStatus;
import com.blobservice.repository.FileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class DownloadService {

    private final FileRepository fileRepository;
    private final MinioService minioService;

    @Value("${cdn.base-url:http://localhost:8080/cdn}")
    private String cdnBaseUrl;

    @Value("${cdn.enabled:true}")
    private boolean cdnEnabled;

    public DownloadResponse getDownloadUrl(UUID fileId) {
        FileEntity fileEntity = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found: " + fileId));

        if (fileEntity.getStatus() != FileStatus.COMPLETED) {
            throw new RuntimeException("File not ready for download. Status: " + fileEntity.getStatus());
        }

        String presignedUrl = minioService.generatePresignedGetUrl(fileEntity.getStorageKey());
        String cdnUrl = buildCdnUrl(fileEntity.getStorageKey());

        return DownloadResponse.builder()
                .fileId(fileEntity.getFileId())
                .filename(fileEntity.getFilename())
                .sizeBytes(fileEntity.getSizeBytes())
                .contentType(fileEntity.getContentType())
                .downloadUrl(presignedUrl)
                .cdnUrl(cdnEnabled ? cdnUrl : null)
                .expiresIn((long) minioService.getPresignedUrlExpiry())
                .supportsRangeRequests(true)
                .build();
    }

    public DownloadResponse getCdnUrl(UUID fileId) {
        FileEntity fileEntity = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found: " + fileId));

        if (fileEntity.getStatus() != FileStatus.COMPLETED) {
            throw new RuntimeException("File not ready for download. Status: " + fileEntity.getStatus());
        }

        if (!cdnEnabled) {
            throw new RuntimeException("CDN is not enabled");
        }

        String cdnUrl = buildCdnUrl(fileEntity.getStorageKey());

        return DownloadResponse.builder()
                .fileId(fileEntity.getFileId())
                .filename(fileEntity.getFilename())
                .sizeBytes(fileEntity.getSizeBytes())
                .contentType(fileEntity.getContentType())
                .cdnUrl(cdnUrl)
                .supportsRangeRequests(true)
                .build();
    }

    private String buildCdnUrl(String storageKey) {
        return String.format("%s/%s", cdnBaseUrl, storageKey);
    }
}
