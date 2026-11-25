package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.client.EmbeddingClient;
import cn.edu.sit.ragbackend.model.DocumentVector;
import cn.edu.sit.ragbackend.entity.EsDocument;
import cn.edu.sit.ragbackend.entity.TextChunk;
import cn.edu.sit.ragbackend.repository.DocumentVectorRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

// 向量化服务类
@Service
public class VectorizationService {

    private static final Logger logger = LoggerFactory.getLogger(VectorizationService.class);

    @Autowired
    private EmbeddingClient embeddingClient;

    @Autowired
    private ElasticsearchService elasticsearchService;

    @Autowired
    private DocumentVectorRepository documentVectorRepository;

    /**
     * 执行向量化操作
     * @param fileMd5 文件指纹
     * @param userId 上传用户ID
     * @param orgTag 组织标签
     * @param isPublic 是否公开
     */
    public void vectorize(String fileMd5, String userId, String orgTag, boolean isPublic) {
        vectorizeWithUsage(fileMd5, userId, orgTag, isPublic, userId);
    }

    public void vectorize(String fileMd5, String userId, String orgTag, boolean isPublic, String requesterId) {
        vectorizeWithUsage(fileMd5, userId, orgTag, isPublic, requesterId);
    }

    public VectorizationUsageResult vectorizeWithUsage(String fileMd5, String userId, String orgTag, boolean isPublic, String requesterId) {
        return vectorizeWithUsage(fileMd5, fileMd5, userId, orgTag, isPublic, requesterId);
    }

    public VectorizationUsageResult vectorizeWithUsage(String documentInstanceId, String fileMd5,
                                                        String userId, String orgTag, boolean isPublic,
                                                        String requesterId) {
        try {
            logger.info("开始向量化文件，documentInstanceId: {}, fileMd5: {}, userId: {}, orgTag: {}, isPublic: {}",
                       documentInstanceId, fileMd5, userId, orgTag, isPublic);
                       
            // 获取文件分块内容
            List<TextChunk> chunks = fetchTextChunks(documentInstanceId);
            if (chunks == null || chunks.isEmpty()) {
                logger.warn("未找到分块内容，documentInstanceId: {}, fileMd5: {}", documentInstanceId, fileMd5);
                return new VectorizationUsageResult(0, 0, embeddingClient.currentModelVersion());
            }

            // 提取文本内容
            List<String> texts = chunks.stream()
                    .map(TextChunk::getContent)
                    .toList();

            // 调用外部模型生成向量
            EmbeddingClient.EmbeddingUsageResult embeddingResult = embeddingClient.embedWithUsage(
                    texts,
                    requesterId,
                    EmbeddingClient.UsageType.UPLOAD
            );
            List<float[]> vectors = embeddingResult.vectors();

            // 构建 Elasticsearch 文档并存储
            List<EsDocument> esDocuments = IntStream.range(0, chunks.size())
                    .mapToObj(i -> new EsDocument(
                            UUID.randomUUID().toString(),
                            fileMd5,
                            chunks.get(i).getDocumentInstanceId(),
                            chunks.get(i).getParentId() == null ? null : String.valueOf(chunks.get(i).getParentId()),
                            chunks.get(i).getChunkId(),
                            chunks.get(i).getContent(),
                            chunks.get(i).getPageNumber(),
                            chunks.get(i).getCharStart(),
                            chunks.get(i).getCharEnd(),
                            chunks.get(i).getSectionPath(),
                            chunks.get(i).getAnchorText(),
                            vectors.get(i),
                            embeddingResult.modelVersion(),
                            userId,
                            orgTag,
                            isPublic
                    ))
                    .toList();

            elasticsearchService.bulkIndex(esDocuments); // 批量存储到 Elasticsearch

            logger.info("向量化完成，documentInstanceId: {}", documentInstanceId);
            return new VectorizationUsageResult(
                    embeddingResult.totalTokens(),
                    chunks.size(),
                    embeddingResult.modelVersion()
            );
        } catch (Exception e) {
            logger.error("向量化失败，documentInstanceId: {}, fileMd5: {}", documentInstanceId, fileMd5, e);
            throw new RuntimeException("向量化失败", e);
        }
    }
    

    /**
     * 获取文件分块内容
     * @param fileMd5 文件指纹
     * @return 分块内容列表
     */
    // 从数据库获取分块内容
    private List<TextChunk> fetchTextChunks(String documentInstanceId) {
        // 调用 Repository 查询数据
        List<DocumentVector> vectors = documentVectorRepository.findByDocumentInstanceIdOrderByChunkIdAsc(documentInstanceId);

        // 转换为 TextChunk 列表
        return vectors.stream()
                .map(vector -> new TextChunk(
                        vector.getChunkId(),
                        vector.getParentId(),
                        vector.getDocumentInstanceId(),
                        vector.getTextContent(),
                        vector.getPageNumber(),
                        vector.getCharStart(),
                        vector.getCharEnd(),
                        vector.getSectionPath(),
                        vector.getAnchorText(),
                        vector.getContentHash()
                ))
                .toList();
    }

    public record VectorizationUsageResult(int actualEmbeddingTokens, int actualChunkCount, String modelVersion) {
    }
}
