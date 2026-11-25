package cn.edu.sit.ragbackend.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * 父块实体：一段较大的上下文正文，存于 MySQL。
 * 子块（document_vectors）命中后，按 parentId 取回完整父块用于构造 LLM 上下文。
 */
@Data
@Entity
@Table(name = "document_parent_chunks")
public class DocumentParentChunk {

    /**
     * 父块唯一标识（作为子块的 parentId）
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 文档实例身份（对应 file_upload.id）
     */
    @Column(name = "document_instance_id", nullable = false, length = 64)
    private String documentInstanceId;

    /**
     * 父块在文档内的顺序索引，从 1 开始
     */
    @Column(name = "parent_index", nullable = false)
    private Integer parentIndex;

    /**
     * 父块正文
     */
    @Column(name = "text", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String text;

    /**
     * PDF 起始页码（非 PDF 为 null）
     */
    @Column(name = "page_start")
    private Integer pageStart;

    /**
     * PDF 结束页码（非 PDF 为 null）
     */
    @Column(name = "page_end")
    private Integer pageEnd;

    /**
     * 章节路径（尽力从 Markdown 标题提取，可能为 null）
     */
    @Column(name = "section_path", length = 512)
    private String sectionPath;

    /**
     * 父块正文的 SHA-256
     */
    @Column(name = "content_hash", length = 64)
    private String contentHash;
}
