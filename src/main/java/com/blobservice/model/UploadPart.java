package com.blobservice.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "upload_parts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@IdClass(UploadPartId.class)
public class UploadPart {

    @Id
    @Column(name = "file_id")
    private UUID fileId;

    @Id
    @Column(name = "part_number")
    private Integer partNumber;

    @Column(name = "etag", nullable = false)
    private String etag;

    @CreationTimestamp
    @Column(name = "uploaded_at")
    private OffsetDateTime uploadedAt;
}
