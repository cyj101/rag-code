package cn.edu.sit.ragbackend.repository;

import cn.edu.sit.ragbackend.model.DocumentParentChunk;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface DocumentParentChunkRepository extends JpaRepository<DocumentParentChunk, Long> {

    List<DocumentParentChunk> findByDocumentInstanceIdOrderByParentIndexAsc(String documentInstanceId);

    long countByDocumentInstanceId(String documentInstanceId);

    @Transactional
    @Modifying
    @Query(value = "DELETE FROM document_parent_chunks WHERE document_instance_id = ?1", nativeQuery = true)
    void deleteByDocumentInstanceId(String documentInstanceId);
}
