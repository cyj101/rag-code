package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.model.DocumentParentChunk;
import cn.edu.sit.ragbackend.model.DocumentVector;
import cn.edu.sit.ragbackend.repository.DocumentParentChunkRepository;
import cn.edu.sit.ragbackend.repository.DocumentVectorRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ParseServiceTest {

    @Mock
    private DocumentVectorRepository documentVectorRepository;

    @Mock
    private DocumentParentChunkRepository documentParentChunkRepository;

    @Mock
    private UsageQuotaService usageQuotaService;

    private ParseService parseService;

    @BeforeEach
    void setUp() {
        parseService = new ParseService();
        ReflectionTestUtils.setField(parseService, "documentVectorRepository", documentVectorRepository);
        ReflectionTestUtils.setField(parseService, "documentParentChunkRepository", documentParentChunkRepository);
        ReflectionTestUtils.setField(parseService, "usageQuotaService", usageQuotaService);
        ReflectionTestUtils.setField(parseService, "chunkSize", 120);
        ReflectionTestUtils.setField(parseService, "parentChunkSize", 300);
        ReflectionTestUtils.setField(parseService, "childOverlapChars", 30);
        ReflectionTestUtils.setField(parseService, "bufferSize", 8192);
        ReflectionTestUtils.setField(parseService, "maxMemoryThreshold", 0.8);
    }

    @Test
    void buildsParentsChildrenWithOverlapAndOffsets() throws Exception {
        when(documentParentChunkRepository.save(any(DocumentParentChunk.class)))
                .thenAnswer(invocation -> {
                    DocumentParentChunk parent = invocation.getArgument(0);
                    parent.setId((long) parent.getParentIndex());
                    return parent;
                });

        StringBuilder text = new StringBuilder();
        text.append("# 政策一\n\n");
        for (int i = 0; i < 30; i++) {
            text.append("这是第").append(i).append("条用于验证父块与子块边界以及句子重叠的规则描述。");
        }
        text.append("\n\n# 政策二\n\n");
        for (int i = 0; i < 30; i++) {
            text.append("第二个章节第").append(i).append("条规则用于覆盖跨父块的切分场景。");
        }

        parseService.parseAndSave("inst-1", "md5-1",
                new ByteArrayInputStream(text.toString().getBytes(StandardCharsets.UTF_8)),
                "1", "org", false);

        ArgumentCaptor<DocumentVector> childCaptor = ArgumentCaptor.forClass(DocumentVector.class);
        org.mockito.Mockito.verify(documentVectorRepository,
                org.mockito.Mockito.atLeastOnce()).save(childCaptor.capture());
        List<DocumentVector> children = childCaptor.getAllValues();
        assertTrue(children.size() >= 4, "应当产生多个子块");

        for (DocumentVector child : children) {
            assertEquals("inst-1", child.getDocumentInstanceId());
            assertNotNull(child.getParentId());
            assertNotNull(child.getCharStart());
            assertNotNull(child.getCharEnd());
            assertTrue(child.getCharEnd() > child.getCharStart());
            assertNotNull(child.getContentHash());
            assertEquals(64, child.getContentHash().length());
        }

        boolean hasOverlap = false;
        for (int i = 0; i < children.size() - 1; i++) {
            DocumentVector a = children.get(i);
            DocumentVector b = children.get(i + 1);
            if (a.getParentId().equals(b.getParentId()) && b.getCharStart() < a.getCharEnd()) {
                hasOverlap = true;
            }
        }
        assertTrue(hasOverlap, "同一父块内的相邻子块应当存在 overlap");
    }

    @Test
    void pdfUsesPageAsParentBoundary() throws Exception {
        when(documentParentChunkRepository.save(any(DocumentParentChunk.class)))
                .thenAnswer(invocation -> {
                    DocumentParentChunk parent = invocation.getArgument(0);
                    parent.setId((long) parent.getParentIndex());
                    return parent;
                });

        byte[] pdfBytes = buildTwoPagePdf();
        parseService.parseAndSave("inst-pdf", "md5-pdf",
                new ByteArrayInputStream(pdfBytes), "1", "org", false);

        ArgumentCaptor<DocumentParentChunk> parentCaptor = ArgumentCaptor.forClass(DocumentParentChunk.class);
        org.mockito.Mockito.verify(documentParentChunkRepository,
                org.mockito.Mockito.atLeastOnce()).save(parentCaptor.capture());
        List<DocumentParentChunk> parents = parentCaptor.getAllValues();
        assertTrue(parents.size() >= 2, "两页 PDF 应当至少产生两个父块");
        assertTrue(parents.stream().anyMatch(p -> Integer.valueOf(1).equals(p.getPageStart())));
        assertTrue(parents.stream().anyMatch(p -> Integer.valueOf(2).equals(p.getPageStart())));
    }

    private byte[] buildTwoPagePdf() throws Exception {
        try (PDDocument document = new PDDocument()) {
            for (int page = 0; page < 2; page++) {
                PDPage pdPage = new PDPage();
                document.addPage(pdPage);
                try (PDPageContentStream stream = new PDPageContentStream(document, pdPage)) {
                    stream.beginText();
                    stream.setFont(PDType1Font.HELVETICA, 12);
                    stream.newLineAtOffset(50, 700);
                    stream.showText("Page " + (page + 1) + " content");
                    for (int i = 0; i < 8; i++) {
                        stream.newLineAtOffset(0, -20);
                        stream.showText("line " + i + " of page " + (page + 1));
                    }
                    stream.endText();
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }
}
