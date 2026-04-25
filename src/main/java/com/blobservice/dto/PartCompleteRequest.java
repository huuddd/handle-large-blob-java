package com.blobservice.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class PartCompleteRequest {
    
    @Min(value = 1, message = "Part number must be >= 1")
    private int partNumber;
    
    @NotBlank(message = "ETag is required")
    private String etag;
}
