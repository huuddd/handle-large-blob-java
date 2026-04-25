package com.blobservice.repository;

import com.blobservice.model.UploadPart;
import com.blobservice.model.UploadPartId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface UploadPartRepository extends JpaRepository<UploadPart, UploadPartId> {

    List<UploadPart> findByFileIdOrderByPartNumberAsc(UUID fileId);

    int countByFileId(UUID fileId);

    void deleteByFileId(UUID fileId);
}
