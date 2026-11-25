package cn.edu.sit.ragbackend.entity;


import lombok.Data;

/**
 * Elasticsearch存储的文档实体类
 * 包含文档内容和权限信息
 */
@Data
public class EsDocument {

    private String id;             // 文档唯一标识
    private String fileMd5;        // 文件指纹
    private String documentInstanceId; // 文档实例身份（file_upload.id）
    private String parentId;        // 父块 ID
    private Integer chunkId;       // 文本分块序号
    private String textContent;    // 文本内容
    private Integer pageNumber;    // PDF 页码
    private Integer charStart;      // 子块在父块中的起始偏移
    private Integer charEnd;        // 子块在父块中的结束偏移
    private String sectionPath;     // 章节路径
    private String anchorText;     // 页内定位锚点
    private float[] vector;        // 向量数据（768维）
    private String modelVersion;   // 向量生成模型版本
    private String userId;         // 上传用户ID
    private String orgTag;         // 组织标签
    private boolean isPublic;      // 是否公开

    /**
     * 默认构造函数，用于Jackson反序列化
     */
    public EsDocument() {
    }

    /**
     * 完整构造函数，包含权限字段
     */
    public EsDocument(String id, String fileMd5, int chunkId, String content,
                     Integer pageNumber, String anchorText,
                     float[] vector, String modelVersion, 
                     String userId, String orgTag, boolean isPublic) {
        this(id, fileMd5, null, null, chunkId, content, pageNumber, null, null, null,
                anchorText, vector, modelVersion, userId, orgTag, isPublic);
    }

    /**
     * 完整构造函数，包含父块/实例身份与字符偏移字段
     */
    public EsDocument(String id, String fileMd5, String documentInstanceId, String parentId,
                     int chunkId, String content,
                     Integer pageNumber, Integer charStart, Integer charEnd, String sectionPath,
                     String anchorText, float[] vector, String modelVersion,
                     String userId, String orgTag, boolean isPublic) {
        this.id = id;
        this.fileMd5 = fileMd5;
        this.documentInstanceId = documentInstanceId;
        this.parentId = parentId;
        this.chunkId = chunkId;
        this.textContent = content;
        this.pageNumber = pageNumber;
        this.charStart = charStart;
        this.charEnd = charEnd;
        this.sectionPath = sectionPath;
        this.anchorText = anchorText;
        this.vector = vector;
        this.modelVersion = modelVersion;
        this.userId = userId;
        this.orgTag = orgTag;
        this.isPublic = isPublic;
    }
    

}
