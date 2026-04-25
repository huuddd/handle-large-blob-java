package com.blobservice.dto;

import com.blobservice.model.FileStatus;
import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.UUID;

@Data
@Builder
public class MultipartStatusResponse {
    private UUID fileId;
    private String filename;
    private FileStatus status;
    private String uploadId;
    private int totalParts;
    private int uploadedParts;
    private List<Integer> missingParts;
    private double progressPercent;
}
