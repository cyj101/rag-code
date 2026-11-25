package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.config.AiProperties;
import cn.edu.sit.ragbackend.entity.SearchResult;
import cn.edu.sit.ragbackend.model.DocumentParentChunk;
import cn.edu.sit.ragbackend.repository.DocumentParentChunkRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RagContextAssemblerTest {

    @Mock
    private DocumentParentChunkRepository parentChunkRepository;

    private RagContextAssembler assembler;

    @BeforeEach
    void setUp() {
        AiProperties properties = new AiProperties();
        properties.getPrompt().setMaxContextItemChars(500);
        properties.getPrompt().setMaxContextTotalChars(1000);
        assembler = new RagContextAssembler(parentChunkRepository, properties);
    }

    @Test
    void deduplicatesChildrenByParentAndExpandsParentText() {
        DocumentParentChunk parent = new DocumentParentChunk();
        parent.setId(9L);
        parent.setText("父块完整正文，包含第一条证据。父块还包含第二条证据。");
        when(parentChunkRepository.findById(anyLong())).thenReturn(Optional.of(parent));

        SearchResult first = child("md5", "inst-1", "9", 1, "子块一");
        SearchResult second = child("md5", "inst-1", "9", 2, "子块二");

        RagContextAssembler.Assembly assembly = assembler.assemble(List.of(first, second));

        assertEquals(1, assembly.items().size(), "同一父块的多个子块应去重为一条");
        assertEquals("父块完整正文，包含第一条证据。父块还包含第二条证据。", assembly.items().get(0).text());
        assertEquals(1, assembly.items().get(0).number());
    }

    @Test
    void respectsTotalCharBudget() {
        AiProperties tight = new AiProperties();
        tight.getPrompt().setMaxContextItemChars(500);
        tight.getPrompt().setMaxContextTotalChars(1000);
        RagContextAssembler tightAssembler = new RagContextAssembler(parentChunkRepository, tight);

        DocumentParentChunk parent = new DocumentParentChunk();
        parent.setId(10L);
        parent.setText("a".repeat(600));
        when(parentChunkRepository.findById(anyLong())).thenReturn(Optional.of(parent));

        SearchResult r1 = child("m1", "i1", "10", 1, "x");
        SearchResult r2 = child("m2", "i2", "11", 1, "y");
        DocumentParentChunk parent2 = new DocumentParentChunk();
        parent2.setId(11L);
        parent2.setText("b".repeat(600));
        when(parentChunkRepository.findById(11L)).thenReturn(Optional.of(parent2));

        RagContextAssembler.Assembly assembly = tightAssembler.assemble(List.of(r1, r2));

        assertTrue(assembly.context().contains("[1]"), "至少保留第一条");
        assertTrue(assembly.context().contains("a".repeat(500)), "单条按 max-context-item-chars 截断");
        assertTrue(assembly.context().contains("…"), "超长单条应带截断标记");
        assertEquals(1, assembly.items().size(), "总预算不足时应裁剪掉第二条");
        assertTrue(!assembly.context().contains("[2]"), "第二条不应进入上下文");
    }

    private SearchResult child(String md5, String instanceId, String parentId, int chunkId, String text) {
        return new SearchResult(
                md5, instanceId, parentId, chunkId, text, 1.0,
                "1", "org", false, "file.md", 1, 0, text.length(), null,
                text, "HYBRID", text
        );
    }
}
