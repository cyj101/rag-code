package cn.edu.sit.ragbackend.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.KnnQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch.core.search.TotalHitsRelation;
import co.elastic.clients.util.ObjectBuilder;
import cn.edu.sit.ragbackend.client.EmbeddingClient;
import cn.edu.sit.ragbackend.entity.EsDocument;
import cn.edu.sit.ragbackend.entity.SearchResult;
import cn.edu.sit.ragbackend.model.FileUpload;
import cn.edu.sit.ragbackend.model.User;
import cn.edu.sit.ragbackend.repository.FileUploadRepository;
import cn.edu.sit.ragbackend.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证 HybridSearchService 生成的 ES 查询在每条召回与降级路径上都携带一致的权限过滤条件。
 * 纯 Mockito 单测：不加载 Spring 上下文，不连接 ES / Kafka / Redis。
 */
@ExtendWith(MockitoExtension.class)
class HybridSearchServiceTest {

    @Mock
    private ElasticsearchClient esClient;

    @Mock
    private EmbeddingClient embeddingClient;

    @Mock
    private UserService userService;

    @Mock
    private UserRepository userRepository;

    @Mock
    private OrgTagCacheService orgTagCacheService;

    @Mock
    private FileUploadRepository fileUploadRepository;

    @InjectMocks
    private HybridSearchService service;

    private final List<SearchRequest> capturedRequests = new ArrayList<>();

    @BeforeEach
    void setUp() {
        capturedRequests.clear();
    }

    @Test
    void hybridKnnAndQueryBothCarryPermissionFilter() throws Exception {
        stubUser("7", "alice", List.of("dept-a", "company"));
        when(embeddingClient.embed(anyList(), anyString(), eq(EmbeddingClient.UsageType.QUERY)))
                .thenReturn(List.of(new float[]{0.1f, 0.2f}));
        captureEmptySearch();

        List<SearchResult> results = service.searchWithPermission("q", "7", 5);

        assertTrue(results.isEmpty());
        assertEquals(1, capturedRequests.size());
        SearchRequest request = capturedRequests.get(0);

        // KNN 分支：预过滤必须携带权限条件，且不要求命中关键词
        assertFalse(request.knn().isEmpty());
        KnnQuery knn = request.knn().get(0);
        assertEquals(150L, knn.k());
        assertEquals(150L, knn.numCandidates());
        assertFalse(knn.filter().isEmpty());
        assertPermissionFilter(knn.filter().get(0), "7", List.of("dept-a", "company"));

        // 关键词分支：命中关键词 + 同一权限条件（语义召回由 KNN 分支承担）
        Query query = request.query();
        assertNotNull(query);
        assertNotNull(query.bool());
        assertEquals("textContent", query.bool().must().get(0).match().field());
        assertFalse(query.bool().filter().isEmpty());
        assertPermissionFilter(query.bool().filter().get(0), "7", List.of("dept-a", "company"));
    }

    @Test
    void permissionFilterOmitsOrgBranchWhenUserHasNoTags() throws Exception {
        stubUser("7", "alice", List.of());
        when(embeddingClient.embed(anyList(), anyString(), eq(EmbeddingClient.UsageType.QUERY)))
                .thenReturn(List.of(new float[]{0.1f, 0.2f}));
        captureEmptySearch();

        service.searchWithPermission("q", "7", 5);

        Query filter = capturedRequests.get(0).knn().get(0).filter().get(0);
        BoolQuery bool = filter.bool();
        assertEquals("1", bool.minimumShouldMatch());
        assertEquals(2, bool.should().size(), "无组织标签时只能退化为本人 OR 公开");
        assertEquals("userId", bool.should().get(0).term().field());
        assertEquals("public", bool.should().get(1).term().field());
    }

    @Test
    void embeddingFailureKeepsPermissionFilterOnTextFallback() throws Exception {
        stubUser("7", "alice", List.of("dept-a"));
        when(embeddingClient.embed(anyList(), anyString(), eq(EmbeddingClient.UsageType.QUERY)))
                .thenThrow(new RuntimeException("embedding down"));
        when(fileUploadRepository.findByFileMd5In(anyList())).thenReturn(List.of());
        when(esClient.search(ArgumentMatchers.<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>>any(),
                eq(EsDocument.class))).thenAnswer(inv -> {
            Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>> fn = inv.getArgument(0);
            capturedRequests.add(fn.apply(new SearchRequest.Builder()).build());
            return response(List.of(hit("doc-1", 1, "7", "dept-a", false)));
        });

        List<SearchResult> results = service.searchWithPermission("q", "7", 5);

        assertEquals(1, capturedRequests.size());
        SearchRequest request = capturedRequests.get(0);
        assertTrue(request.knn().isEmpty(), "向量生成失败后只走文本降级");
        assertNotNull(request.query());
        assertEquals("textContent", request.query().bool().must().get(0).match().field());
        assertFalse(request.query().bool().filter().isEmpty());
        assertPermissionFilter(request.query().bool().filter().get(0), "7", List.of("dept-a"));
        assertEquals(0.3d, request.minScore(), 1e-9);
        assertEquals(1, results.size());
        assertEquals("7", results.get(0).getUserId());
        assertEquals("dept-a", results.get(0).getOrgTag());
        assertFalse(results.get(0).getIsPublic());
        assertEquals("TEXT_ONLY", results.get(0).getRetrievalMode());
    }

    @Test
    void anonymousSearchIsPublicOnly() throws Exception {
        when(embeddingClient.embed(anyList(), anyString(), eq(EmbeddingClient.UsageType.QUERY)))
                .thenReturn(List.of(new float[]{0.1f, 0.2f}));
        captureEmptySearch();

        service.search("q", 5);

        assertEquals(1, capturedRequests.size());
        SearchRequest request = capturedRequests.get(0);
        assertPublicOnlyFilter(request.knn().get(0).filter().get(0));
        assertPublicOnlyFilter(request.query().bool().filter().get(0));
        assertEquals("textContent", request.query().bool().must().get(0).match().field());
    }

    @Test
    void unresolvedUserFailsClosedWithoutCallingEs() throws Exception {
        when(userRepository.findById(7L)).thenReturn(Optional.empty());

        List<SearchResult> results = service.searchWithPermission("q", "7", 5);

        assertTrue(results.isEmpty());
        verify(esClient, never()).search(
                ArgumentMatchers.<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>>any(),
                eq(EsDocument.class));
        verify(embeddingClient, never()).embed(anyList(), anyString(), eq(EmbeddingClient.UsageType.QUERY));
    }

    private void stubUser(String userId, String username, List<String> tags) {
        User user = new User();
        user.setId(Long.parseLong(userId));
        user.setUsername(username);
        when(userRepository.findById(Long.parseLong(userId))).thenReturn(Optional.of(user));
        when(orgTagCacheService.getUserEffectiveOrgTags(username)).thenReturn(tags);
    }

    private void captureEmptySearch() throws Exception {
        when(esClient.search(ArgumentMatchers.<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>>any(),
                eq(EsDocument.class))).thenAnswer(inv -> {
            Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>> fn = inv.getArgument(0);
            capturedRequests.add(fn.apply(new SearchRequest.Builder()).build());
            return response(List.of());
        });
    }

    private static void assertPermissionFilter(Query filter, String userId, List<String> tags) {
        assertNotNull(filter);
        assertNotNull(filter.bool());
        BoolQuery bool = filter.bool();
        assertEquals("1", bool.minimumShouldMatch());
        List<Query> should = bool.should();
        assertEquals(tags.isEmpty() ? 2 : 3, should.size());
        assertEquals("userId", should.get(0).term().field());
        assertEquals(userId, should.get(0).term().value().stringValue());
        assertEquals("public", should.get(1).term().field());
        assertTrue(should.get(1).term().value().booleanValue());
        if (!tags.isEmpty()) {
            assertEquals("orgTag", should.get(2).terms().field());
            List<String> actualTags = should.get(2).terms().terms().value().stream()
                    .map(FieldValue::stringValue)
                    .toList();
            assertEquals(tags, actualTags);
        }
    }

    private static void assertPublicOnlyFilter(Query filter) {
        assertNotNull(filter);
        assertTrue(filter.isTerm());
        assertEquals("public", filter.term().field());
        assertTrue(filter.term().value().booleanValue());
    }

    private static Hit<EsDocument> hit(String id, int chunkId, String userId, String orgTag, boolean isPublic) {
        EsDocument doc = new EsDocument(id, "md5", chunkId, "text-" + id,
                null, null, null, "v1", userId, orgTag, isPublic);
        return Hit.of(h -> h.index("knowledge_base").id(id).score(1.0).source(doc));
    }

    private static SearchResponse<EsDocument> response(List<Hit<EsDocument>> hits) {
        return SearchResponse.of(r -> r
                .took(1)
                .timedOut(false)
                .shards(s -> s.total(1).successful(1).failed(0))
                .hits(h -> h.hits(hits).total(t -> t.value(hits.size()).relation(TotalHitsRelation.Eq)).maxScore(1.0)));
    }
}
