package com.blobservice.dto;

import lombok.Builder;
import lombok.Data;

import java.util.UUID;

@Data
@Builder
public class DownloadResponse {
    private UUID fileId;
    private String filename;
    private Long sizeBytes;
    private String contentType;
    private String downloadUrl;
    private String cdnUrl;
    private Long expiresIn;
    private boolean supportsRangeRequests;
}
