package cn.edu.sit.ragbackend.model;

import jakarta.persistence.*;
import lombok.Data;

import java.sql.Blob;

/**
 * 文档向量实体类
 * 用于存储文本分块和相关元数据
 */
@Data
@Entity
@Table(name = "document_vectors")
public class DocumentVector {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long vectorId;

    @Column(nullable = false, length = 32)
    private String fileMd5;

    @Column(nullable = false)
    private Integer chunkId;

    /**
     * 父块 ID，关联 document_parent_chunks.id
     */
    @Column(name = "parent_id")
    private Long parentId;

    /**
     * 稳定的文档实例身份（对应 file_upload.id），用于跨用户隔离与删除/重建
     */
    @Column(name = "document_instance_id", length = 64)
    private String documentInstanceId;

    /**
     * 子块在父块正文中的起始字符偏移
     */
    @Column(name = "char_start")
    private Integer charStart;

    /**
     * 子块在父块正文中的结束字符偏移（不含）
     */
    @Column(name = "char_end")
    private Integer charEnd;

    /**
     * 子块正文的 SHA-256，用于幂等与完整性校验
     */
    @Column(name = "content_hash", length = 64)
    private String contentHash;

    /**
     * 章节路径（从父块继承，供 ES 子块索引）
     */
    @Column(name = "section_path", length = 512)
    private String sectionPath;

    @Lob
    private String textContent;

    @Column(name = "page_number")
    private Integer pageNumber;

    @Column(name = "anchor_text", length = 512)
    private String anchorText;

    @Column(length = 32)
    private String modelVersion;
    
    /**
     * 上传用户ID
     */
    @Column(nullable = false, name = "user_id", length = 64)
    private String userId;
    
    /**
     * 文件所属组织标签
     */
    @Column(name = "org_tag", length = 50)
    private String orgTag;
    
    /**
     * 文件是否公开
     */
    @Column(name = "is_public", nullable = false)
    private boolean isPublic = false;
}
