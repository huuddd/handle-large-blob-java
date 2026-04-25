package com.blobservice.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class UploadRequest {
    
    @NotBlank(message = "Filename is required")
    private String filename;
    
    @Min(value = 1, message = "Size must be positive")
    private Long sizeBytes;
    
    private String contentType = "application/octet-stream";
    
    private String userId = "anonymous";
}
