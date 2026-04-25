package com.blobservice.repository;

import com.blobservice.model.FileEntity;
import com.blobservice.model.FileStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface FileRepository extends JpaRepository<FileEntity, UUID> {

    Optional<FileEntity> findByStorageKey(String storageKey);

    List<FileEntity> findByUserId(String userId);

    List<FileEntity> findByStatus(FileStatus status);

    @Query("SELECT f FROM FileEntity f WHERE f.status IN :statuses AND f.updatedAt < :threshold")
    List<FileEntity> findStaleUploads(
            @Param("statuses") List<FileStatus> statuses,
            @Param("threshold") OffsetDateTime threshold
    );

    @Query("SELECT f FROM FileEntity f WHERE f.status = :status AND f.userId = :userId ORDER BY f.createdAt DESC")
    List<FileEntity> findByStatusAndUserIdOrderByCreatedAtDesc(
            @Param("status") FileStatus status,
            @Param("userId") String userId
    );
}
