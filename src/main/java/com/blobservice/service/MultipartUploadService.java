package com.blobservice.service;

import com.blobservice.config.MinioConfig;
import com.blobservice.dto.FileResponse;
import com.blobservice.dto.MultipartInitResponse;
import com.blobservice.dto.MultipartStatusResponse;
import com.blobservice.dto.PartCompleteRequest;
import com.blobservice.model.FileEntity;
import com.blobservice.model.FileStatus;
import com.blobservice.model.UploadPart;
import com.blobservice.repository.FileRepository;
import com.blobservice.repository.UploadPartRepository;
import io.minio.*;
import io.minio.messages.Part;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Service
@RequiredArgsConstructor
@Slf4j
public class MultipartUploadService {

    private final MinioClient minioClient;
    private final MinioConfig minioConfig;
    private final FileRepository fileRepository;
    private final UploadPartRepository uploadPartRepository;
    private final MinioService minioService;

    @Transactional
    public MultipartInitResponse initiateMultipart(UUID fileId) {
        FileEntity fileEntity = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found: " + fileId));

        if (fileEntity.getUploadId() != null) {
            log.info("Resuming existing multipart upload for file: {}", fileId);
            return buildMultipartResponse(fileEntity);
        }

        try {
            CreateMultipartUploadResponse response = minioClient.createMultipartUpload(
                    CreateMultipartUploadArgs.builder()
                            .bucket(minioConfig.getBucket())
                            .object(fileEntity.getStorageKey())
                            .contentType(fileEntity.getContentType())
                            .build()
            );

            String uploadId = response.result().uploadId();
            fileEntity.setUploadId(uploadId);
            fileEntity.setStatus(FileStatus.UPLOADING);
            fileRepository.save(fileEntity);

            log.info("Initiated multipart upload for file: {}, uploadId: {}", fileId, uploadId);
            return buildMultipartResponse(fileEntity);

        } catch (Exception e) {
            log.error("Failed to initiate multipart upload for file: {}", fileId, e);
            throw new RuntimeException("Failed to initiate multipart upload", e);
        }
    }

    private MultipartInitResponse buildMultipartResponse(FileEntity fileEntity) {
        long partSize = minioConfig.getPartSize();
        int totalParts = (int) Math.ceil((double) fileEntity.getSizeBytes() / partSize);

        List<MultipartInitResponse.PartUploadInfo> parts = new ArrayList<>();

        for (int i = 1; i <= totalParts; i++) {
            long offset = (long) (i - 1) * partSize;
            long size = Math.min(partSize, fileEntity.getSizeBytes() - offset);

            try {
                String uploadUrl = minioClient.getPresignedObjectUrl(
                        GetPresignedObjectUrlArgs.builder()
                                .method(io.minio.http.Method.PUT)
                                .bucket(minioConfig.getBucket())
                                .object(fileEntity.getStorageKey())
                                .expiry(minioConfig.getPresignedUrlExpiry(), TimeUnit.SECONDS)
                                .extraQueryParams(Map.of(
                                        "partNumber", String.valueOf(i),
                                        "uploadId", fileEntity.getUploadId()
                                ))
                                .build()
                );

                parts.add(MultipartInitResponse.PartUploadInfo.builder()
                        .partNumber(i)
                        .offset(offset)
                        .size(size)
                        .uploadUrl(uploadUrl)
                        .build());

            } catch (Exception e) {
                log.error("Failed to generate presigned URL for part {}", i, e);
                throw new RuntimeException("Failed to generate part upload URL", e);
            }
        }

        return MultipartInitResponse.builder()
                .fileId(fileEntity.getFileId())
                .uploadId(fileEntity.getUploadId())
                .totalParts(totalParts)
                .partSize(partSize)
                .parts(parts)
                .build();
    }

    @Transactional
    public void recordPartUpload(UUID fileId, PartCompleteRequest request) {
        FileEntity fileEntity = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found: " + fileId));

        if (fileEntity.getStatus() == FileStatus.COMPLETED) {
            log.warn("File {} already completed, ignoring part upload", fileId);
            return;
        }

        UploadPart uploadPart = UploadPart.builder()
                .fileId(fileId)
                .partNumber(request.getPartNumber())
                .etag(request.getEtag().replace("\"", ""))
                .build();

        uploadPartRepository.save(uploadPart);
        log.info("Recorded part {} for file {}, etag: {}", 
                request.getPartNumber(), fileId, request.getEtag());
    }

    public MultipartStatusResponse getUploadStatus(UUID fileId) {
        FileEntity fileEntity = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found: " + fileId));

        long partSize = minioConfig.getPartSize();
        int totalParts = (int) Math.ceil((double) fileEntity.getSizeBytes() / partSize);

        List<UploadPart> uploadedParts = uploadPartRepository.findByFileIdOrderByPartNumberAsc(fileId);
        Set<Integer> uploadedPartNumbers = uploadedParts.stream()
                .map(UploadPart::getPartNumber)
                .collect(Collectors.toSet());

        List<Integer> missingParts = IntStream.rangeClosed(1, totalParts)
                .filter(i -> !uploadedPartNumbers.contains(i))
                .boxed()
                .collect(Collectors.toList());

        double progress = totalParts > 0 
                ? (double) uploadedParts.size() / totalParts * 100 
                : 0;

        return MultipartStatusResponse.builder()
                .fileId(fileId)
                .filename(fileEntity.getFilename())
                .status(fileEntity.getStatus())
                .uploadId(fileEntity.getUploadId())
                .totalParts(totalParts)
                .uploadedParts(uploadedParts.size())
                .missingParts(missingParts)
                .progressPercent(Math.round(progress * 100.0) / 100.0)
                .build();
    }

    @Transactional
    public FileResponse completeMultipartUpload(UUID fileId) {
        FileEntity fileEntity = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found: " + fileId));

        if (fileEntity.getStatus() == FileStatus.COMPLETED) {
            log.warn("File {} already completed", fileId);
            return toFileResponse(fileEntity);
        }

        if (fileEntity.getUploadId() == null) {
            throw new RuntimeException("No multipart upload in progress for file: " + fileId);
        }

        List<UploadPart> uploadedParts = uploadPartRepository.findByFileIdOrderByPartNumberAsc(fileId);
        
        long partSize = minioConfig.getPartSize();
        int expectedParts = (int) Math.ceil((double) fileEntity.getSizeBytes() / partSize);

        if (uploadedParts.size() != expectedParts) {
            throw new RuntimeException(String.format(
                    "Incomplete upload: expected %d parts, got %d", 
                    expectedParts, uploadedParts.size()));
        }

        try {
            Part[] parts = uploadedParts.stream()
                    .map(p -> new Part(p.getPartNumber(), p.getEtag()))
                    .toArray(Part[]::new);

            minioClient.completeMultipartUpload(
                    CompleteMultipartUploadArgs.builder()
                            .bucket(minioConfig.getBucket())
                            .object(fileEntity.getStorageKey())
                            .uploadId(fileEntity.getUploadId())
                            .parts(parts)
                            .build()
            );

            fileEntity.setStatus(FileStatus.COMPLETED);
            fileRepository.save(fileEntity);

            log.info("Completed multipart upload for file: {}", fileId);
            return toFileResponse(fileEntity);

        } catch (Exception e) {
            log.error("Failed to complete multipart upload for file: {}", fileId, e);
            fileEntity.setStatus(FileStatus.FAILED);
            fileRepository.save(fileEntity);
            throw new RuntimeException("Failed to complete multipart upload", e);
        }
    }

    @Transactional
    public void abortMultipartUpload(UUID fileId) {
        FileEntity fileEntity = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found: " + fileId));

        if (fileEntity.getUploadId() == null) {
            log.warn("No multipart upload to abort for file: {}", fileId);
            return;
        }

        try {
            minioClient.abortMultipartUpload(
                    AbortMultipartUploadArgs.builder()
                            .bucket(minioConfig.getBucket())
                            .object(fileEntity.getStorageKey())
                            .uploadId(fileEntity.getUploadId())
                            .build()
            );

            uploadPartRepository.deleteByFileId(fileId);
            fileEntity.setStatus(FileStatus.FAILED);
            fileEntity.setUploadId(null);
            fileRepository.save(fileEntity);

            log.info("Aborted multipart upload for file: {}", fileId);

        } catch (Exception e) {
            log.error("Failed to abort multipart upload for file: {}", fileId, e);
            throw new RuntimeException("Failed to abort multipart upload", e);
        }
    }

    public MultipartInitResponse getResumableUploadUrls(UUID fileId) {
        FileEntity fileEntity = fileRepository.findById(fileId)
                .orElseThrow(() -> new RuntimeException("File not found: " + fileId));

        if (fileEntity.getUploadId() == null) {
            throw new RuntimeException("No multipart upload in progress. Call initiate first.");
        }

        List<UploadPart> uploadedParts = uploadPartRepository.findByFileIdOrderByPartNumberAsc(fileId);
        Set<Integer> uploadedPartNumbers = uploadedParts.stream()
                .map(UploadPart::getPartNumber)
                .collect(Collectors.toSet());

        long partSize = minioConfig.getPartSize();
        int totalParts = (int) Math.ceil((double) fileEntity.getSizeBytes() / partSize);

        List<MultipartInitResponse.PartUploadInfo> missingPartsInfo = new ArrayList<>();

        for (int i = 1; i <= totalParts; i++) {
            if (uploadedPartNumbers.contains(i)) {
                continue;
            }

            long offset = (long) (i - 1) * partSize;
            long size = Math.min(partSize, fileEntity.getSizeBytes() - offset);

            try {
                String uploadUrl = minioClient.getPresignedObjectUrl(
                        GetPresignedObjectUrlArgs.builder()
                                .method(io.minio.http.Method.PUT)
                                .bucket(minioConfig.getBucket())
                                .object(fileEntity.getStorageKey())
                                .expiry(minioConfig.getPresignedUrlExpiry(), TimeUnit.SECONDS)
                                .extraQueryParams(Map.of(
                                        "partNumber", String.valueOf(i),
                                        "uploadId", fileEntity.getUploadId()
                                ))
                                .build()
                );

                missingPartsInfo.add(MultipartInitResponse.PartUploadInfo.builder()
                        .partNumber(i)
                        .offset(offset)
                        .size(size)
                        .uploadUrl(uploadUrl)
                        .build());

            } catch (Exception e) {
                log.error("Failed to generate presigned URL for part {}", i, e);
                throw new RuntimeException("Failed to generate part upload URL", e);
            }
        }

        return MultipartInitResponse.builder()
                .fileId(fileEntity.getFileId())
                .uploadId(fileEntity.getUploadId())
                .totalParts(totalParts)
                .partSize(partSize)
                .parts(missingPartsInfo)
                .build();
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
}
