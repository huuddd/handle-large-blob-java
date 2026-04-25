package com.blobservice.model;

import lombok.*;

import java.io.Serializable;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class UploadPartId implements Serializable {
    private UUID fileId;
    private Integer partNumber;
}
