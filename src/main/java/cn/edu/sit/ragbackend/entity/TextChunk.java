package cn.edu.sit.ragbackend.entity;

import lombok.Getter;
import lombok.Setter;

// 文件分块内容实体类
@Setter
@Getter
public class TextChunk {

    // Getters/Setters
    private int chunkId;       // 分块序号
    private Long parentId;     // 父块 ID
    private String documentInstanceId; // 文档实例身份
    private String content;    // 分块内容
    private Integer pageNumber; // PDF 页码
    private Integer charStart;  // 子块在父块中的起始偏移
    private Integer charEnd;    // 子块在父块中的结束偏移
    private String sectionPath; // 章节路径
    private String anchorText; // 页内定位锚点
    private String contentHash; // 子块正文 SHA-256

    // 构造方法
    public TextChunk(int chunkId, String content) {
        this(chunkId, content, null, null);
    }

    public TextChunk(int chunkId, String content, Integer pageNumber, String anchorText) {
        this(chunkId, null, null, content, pageNumber, null, null, null, anchorText, null);
    }

    public TextChunk(int chunkId, Long parentId, String documentInstanceId, String content,
                     Integer pageNumber, Integer charStart, Integer charEnd, String sectionPath,
                     String anchorText, String contentHash) {
        this.chunkId = chunkId;
        this.parentId = parentId;
        this.documentInstanceId = documentInstanceId;
        this.content = content;
        this.pageNumber = pageNumber;
        this.charStart = charStart;
        this.charEnd = charEnd;
        this.sectionPath = sectionPath;
        this.anchorText = anchorText;
        this.contentHash = contentHash;
    }
}
