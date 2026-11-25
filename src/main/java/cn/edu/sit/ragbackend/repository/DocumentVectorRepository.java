package cn.edu.sit.ragbackend.repository;

import cn.edu.sit.ragbackend.model.DocumentVector;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface DocumentVectorRepository extends JpaRepository<DocumentVector, Long> {
    List<DocumentVector> findByFileMd5(String fileMd5); // 查询某文件的所有分块

    List<DocumentVector> findByDocumentInstanceIdOrderByChunkIdAsc(String documentInstanceId);

    List<DocumentVector> findByParentIdOrderByChunkIdAsc(Long parentId);

    long countByFileMd5(String fileMd5);

    long countByDocumentInstanceId(String documentInstanceId);

    long countByFileMd5AndPageNumberIsNotNull(String fileMd5);
    
    /**
     * 删除指定文件MD5的所有文档向量记录
     * 
     * @param fileMd5 文件MD5
     */
    @Transactional
    @Modifying
    @Query(value = "DELETE FROM document_vectors WHERE file_md5 = ?1", nativeQuery = true)
    void deleteByFileMd5(String fileMd5);

    /**
     * 删除指定文档实例的所有子块
     */
    @Transactional
    @Modifying
    @Query(value = "DELETE FROM document_vectors WHERE document_instance_id = ?1", nativeQuery = true)
    void deleteByDocumentInstanceId(String documentInstanceId);
}
