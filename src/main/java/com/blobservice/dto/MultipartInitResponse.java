package com.blobservice.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.UUID;

@Data
@Builder
public class MultipartInitResponse {
    private UUID fileId;
    private String uploadId;
    private int totalParts;
    private long partSize;
    private List<PartUploadInfo> parts;

    @Data
    @Builder
    public static class PartUploadInfo {
        private int partNumber;
        private long offset;
        private long size;
        private String uploadUrl;
    }
}
