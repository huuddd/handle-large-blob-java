package com.blobservice.dto;

import com.blobservice.model.FileStatus;
import lombok.Builder;
import lombok.Data;

import java.util.UUID;

@Data
@Builder
public class UploadResponse {
    private UUID fileId;
    private String filename;
    private Long sizeBytes;
    private String contentType;
    private FileStatus status;
    private String uploadUrl;
    private String uploadMethod;
    private Long expiresIn;
}
