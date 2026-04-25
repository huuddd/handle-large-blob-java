package com.blobservice.dto;

import com.blobservice.model.FileStatus;
import lombok.Builder;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

@Data
@Builder
public class FileResponse {
    private UUID fileId;
    private String userId;
    private String filename;
    private Long sizeBytes;
    private String contentType;
    private FileStatus status;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private String downloadUrl;
}
