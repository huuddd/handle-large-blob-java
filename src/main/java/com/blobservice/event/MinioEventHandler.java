package com.blobservice.event;

import com.blobservice.model.FileEntity;
import com.blobservice.model.FileStatus;
import com.blobservice.repository.FileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

@Service
@RequiredArgsConstructor
@Slf4j
public class MinioEventHandler {

    private final FileRepository fileRepository;

    @Transactional
    public void handleObjectCreated(MinioEvent event) {
        if (event.getRecords() == null || event.getRecords().isEmpty()) {
            log.warn("Received empty MinIO event");
            return;
        }

        for (MinioEvent.Record record : event.getRecords()) {
            processRecord(record);
        }
    }

    private void processRecord(MinioEvent.Record record) {
        String eventName = record.getEventName();
        
        if (!eventName.startsWith("s3:ObjectCreated")) {
            log.debug("Ignoring non-create event: {}", eventName);
            return;
        }

        MinioEvent.S3Object s3Object = record.getS3().getObject();
        String storageKey = URLDecoder.decode(s3Object.getKey(), StandardCharsets.UTF_8);

        log.info("Processing ObjectCreated event for key: {}", storageKey);

        fileRepository.findByStorageKey(storageKey)
                .ifPresentOrElse(
                        file -> updateFileStatus(file, s3Object),
                        () -> log.warn("No file record found for storage key: {}", storageKey)
                );
    }

    private void updateFileStatus(FileEntity file, MinioEvent.S3Object s3Object) {
        if (file.getStatus() == FileStatus.COMPLETED) {
            log.debug("File {} already completed, ignoring event", file.getFileId());
            return;
        }

        if (file.getUploadId() != null) {
            log.debug("File {} is multipart upload, ignoring simple object event", file.getFileId());
            return;
        }

        file.setStatus(FileStatus.COMPLETED);
        if (s3Object.getSize() != null) {
            file.setSizeBytes(s3Object.getSize());
        }
        fileRepository.save(file);

        log.info("Updated file {} status to COMPLETED via MinIO event", file.getFileId());
    }

    @Transactional
    public void handleObjectRemoved(MinioEvent event) {
        if (event.getRecords() == null || event.getRecords().isEmpty()) {
            return;
        }

        for (MinioEvent.Record record : event.getRecords()) {
            String eventName = record.getEventName();
            
            if (!eventName.startsWith("s3:ObjectRemoved")) {
                continue;
            }

            String storageKey = URLDecoder.decode(
                    record.getS3().getObject().getKey(), 
                    StandardCharsets.UTF_8
            );

            log.info("Processing ObjectRemoved event for key: {}", storageKey);

            fileRepository.findByStorageKey(storageKey)
                    .ifPresent(file -> {
                        file.setStatus(FileStatus.FAILED);
                        fileRepository.save(file);
                        log.info("Marked file {} as FAILED due to object removal", file.getFileId());
                    });
        }
    }
}
