package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.model.DocumentParentChunk;
import cn.edu.sit.ragbackend.model.DocumentVector;
import cn.edu.sit.ragbackend.repository.DocumentParentChunkRepository;
import cn.edu.sit.ragbackend.repository.DocumentVectorRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.tika.exception.TikaException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.xml.sax.SAXException;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 文档解析与父子切块服务。
 * <p>
 * 产出两类数据：
 * <ul>
 *   <li>父块：document_parent_chunks，正文存 MySQL，按 documentInstanceId + parentIndex 组织；</li>
 *   <li>子块：document_vectors，检索与 ES 索引的最小单元，带 parentId / charStart / charEnd / contentHash。</li>
 * </ul>
 * 子块之间按句子边界做 overlap，父块优先在段落边界切分；PDF 按页切父块。
 */
@Service
public class ParseService {

    private static final Logger logger = LoggerFactory.getLogger(ParseService.class);
    private static final int PDF_BOUNDARY_SCAN_LINES = 3;
    private static final int PDF_BOILERPLATE_MIN_LENGTH = 4;
    private static final int PDF_BOILERPLATE_MAX_LENGTH = 120;

    @Autowired
    private DocumentVectorRepository documentVectorRepository;

    @Autowired
    private DocumentParentChunkRepository documentParentChunkRepository;

    @Autowired
    private UsageQuotaService usageQuotaService;

    @Value("${file.parsing.chunk-size:400}")
    private int chunkSize;

    @Value("${file.parsing.parent-chunk-size:1600}")
    private int parentChunkSize;

    @Value("${file.parsing.child-overlap-chars:100}")
    private int childOverlapChars;

    @Value("${file.parsing.buffer-size:8192}")
    private int bufferSize;

    @Value("${file.parsing.max-memory-threshold:0.8}")
    private double maxMemoryThreshold;

    public ParseService() {
    }

    /**
     * 以稳定文档实例身份解析并保存父子块。
     *
     * @param documentInstanceId 文档实例身份（对应 file_upload.id），保证跨用户隔离
     */
    public void parseAndSave(String documentInstanceId, String fileMd5, InputStream fileStream,
                             String userId, String orgTag, boolean isPublic) throws IOException, TikaException {
        logger.info("开始解析文件，documentInstanceId: {}, fileMd5: {}, userId: {}, orgTag: {}, isPublic: {}",
                documentInstanceId, fileMd5, userId, orgTag, isPublic);
        checkMemoryThreshold();

        try (BufferedInputStream bufferedStream = new BufferedInputStream(fileStream, bufferSize)) {
            if (isPdfDocument(bufferedStream)) {
                parsePdfAndSave(documentInstanceId, fileMd5, bufferedStream, userId, orgTag, isPublic);
                logger.info("PDF 页级解析完成，documentInstanceId: {}", documentInstanceId);
                return;
            }

            String fullText = extractTextWithTika(bufferedStream);
            processDocumentText(documentInstanceId, fileMd5, fullText, userId, orgTag, isPublic, null);
            logger.info("文本解析完成，documentInstanceId: {}, 正文长度: {}", documentInstanceId, fullText.length());
        } catch (SAXException e) {
            logger.error("文档解析失败，documentInstanceId: {}", documentInstanceId, e);
            throw new RuntimeException("文档解析失败", e);
        }
    }

    /**
     * 兼容旧调用：无 file_upload 实例时，退化为以 fileMd5 作为实例身份（仅用于独立解析接口）。
     */
    public void parseAndSave(String fileMd5, InputStream fileStream,
                             String userId, String orgTag, boolean isPublic) throws IOException, TikaException {
        parseAndSave(fileMd5, fileMd5, fileStream, userId, orgTag, isPublic);
    }

    /**
     * 兼容旧版本的解析方法
     */
    public void parseAndSave(String fileMd5, InputStream fileStream) throws IOException, TikaException {
        parseAndSave(fileMd5, fileStream, "unknown", "DEFAULT", false);
    }

    public EmbeddingEstimate estimateEmbeddingUsage(InputStream fileStream) throws IOException, TikaException {
        logger.info("开始估算文档 Embedding Token");
        checkMemoryThreshold();

        try (BufferedInputStream bufferedStream = new BufferedInputStream(fileStream, bufferSize)) {
            if (isPdfDocument(bufferedStream)) {
                return estimatePdfEmbeddingUsage(bufferedStream);
            }
            String fullText = extractTextWithTika(bufferedStream);
            List<String> children = collectChildren(fullText);
            return new EmbeddingEstimate(usageQuotaService.estimateEmbeddingTokens(children), children.size());
        } catch (SAXException e) {
            logger.error("文档 Embedding Token 估算失败", e);
            throw new RuntimeException("文档 Embedding Token 估算失败", e);
        }
    }

    private void checkMemoryThreshold() {
        Runtime runtime = Runtime.getRuntime();
        long maxMemory = runtime.maxMemory();
        long usedMemory = runtime.totalMemory() - runtime.freeMemory();
        double memoryUsage = (double) usedMemory / maxMemory;

        if (memoryUsage > maxMemoryThreshold) {
            logger.warn("内存使用率过高: {:.2f}%, 触发垃圾回收", memoryUsage * 100);
            System.gc();
            usedMemory = runtime.totalMemory() - runtime.freeMemory();
            memoryUsage = (double) usedMemory / maxMemory;
            if (memoryUsage > maxMemoryThreshold) {
                throw new RuntimeException("内存不足，无法处理大文件。当前使用率: "
                        + String.format("%.2f%%", memoryUsage * 100));
            }
        }
    }

    private String extractTextWithTika(BufferedInputStream bufferedStream)
            throws IOException, SAXException, TikaException {
        BodyContentHandler handler = new BodyContentHandler(-1);
        AutoDetectParser parser = new AutoDetectParser();
        parser.parse(bufferedStream, handler, new Metadata(), new ParseContext());
        return handler.toString();
    }

    private void parsePdfAndSave(String documentInstanceId, String fileMd5, InputStream fileStream,
                                 String userId, String orgTag, boolean isPublic) throws IOException {
        try (PDDocument document = PDDocument.load(fileStream)) {
            List<String> cleanedPageTexts = extractCleanPdfPageTexts(document);
            for (int pageNumber = 1; pageNumber <= cleanedPageTexts.size(); pageNumber++) {
                String pageText = cleanedPageTexts.get(pageNumber - 1);
                if (pageText == null || pageText.isBlank()) {
                    continue;
                }
                processDocumentText(documentInstanceId, fileMd5, pageText, userId, orgTag, isPublic, pageNumber);
            }
        }
    }

    private EmbeddingEstimate estimatePdfEmbeddingUsage(InputStream fileStream) throws IOException {
        try (PDDocument document = PDDocument.load(fileStream)) {
            long estimatedTokens = 0L;
            int estimatedChunkCount = 0;
            for (String pageText : extractCleanPdfPageTexts(document)) {
                if (pageText == null || pageText.isBlank()) {
                    continue;
                }
                List<String> children = collectChildren(pageText);
                estimatedChunkCount += children.size();
                estimatedTokens += usageQuotaService.estimateEmbeddingTokens(children);
            }
            return new EmbeddingEstimate(estimatedTokens, estimatedChunkCount);
        }
    }

    /**
     * 将一段文本（整篇或一页）切成父块，再切成带 overlap 的子块并落库。
     */
    private void processDocumentText(String documentInstanceId, String fileMd5, String text,
                                     String userId, String orgTag, boolean isPublic,
                                     Integer pageNumber) {
        if (text == null || text.isBlank()) {
            return;
        }
        List<String> parents = splitIntoParents(text, parentChunkSize);
        int chunkCounter = 0;
        for (int parentIndex = 0; parentIndex < parents.size(); parentIndex++) {
            String parentText = parents.get(parentIndex);
            DocumentParentChunk parent = new DocumentParentChunk();
            parent.setDocumentInstanceId(documentInstanceId);
            parent.setParentIndex(parentIndex + 1);
            parent.setText(parentText);
            parent.setPageStart(pageNumber);
            parent.setPageEnd(pageNumber);
            parent.setSectionPath(deriveSectionPath(parentText));
            parent.setContentHash(sha256Hex(parentText));
            parent = documentParentChunkRepository.save(parent);

            List<ChildSlice> children = splitIntoChildrenWithOverlap(parentText, chunkSize, childOverlapChars);
            for (ChildSlice child : children) {
                chunkCounter++;
                DocumentVector vector = new DocumentVector();
                vector.setFileMd5(fileMd5);
                vector.setDocumentInstanceId(documentInstanceId);
                vector.setParentId(parent.getId());
                vector.setChunkId(chunkCounter);
                vector.setTextContent(child.text());
                vector.setCharStart(child.start());
                vector.setCharEnd(child.end());
                vector.setContentHash(sha256Hex(child.text()));
                vector.setSectionPath(parent.getSectionPath());
                vector.setPageNumber(pageNumber);
                vector.setAnchorText(buildAnchorText(child.text()));
                vector.setUserId(userId);
                vector.setOrgTag(orgTag);
                vector.setPublic(isPublic);
                documentVectorRepository.save(vector);
            }
            logger.debug("父块 #{} 保存完成，子块数: {}", parentIndex + 1, children.size());
        }
    }

    private List<String> collectChildren(String text) {
        List<String> children = new ArrayList<>();
        for (String parent : splitIntoParents(text, parentChunkSize)) {
            splitIntoChildrenWithOverlap(parent, chunkSize, childOverlapChars)
                    .forEach(slice -> children.add(slice.text()));
        }
        return children;
    }

    /**
     * 按段落/句子边界把文本切成父块。
     */
    private List<String> splitIntoParents(String text, int parentSize) {
        List<String> chunks = new ArrayList<>();
        String[] paragraphs = text.split("\n\n+");
        StringBuilder current = new StringBuilder();
        for (String paragraph : paragraphs) {
            if (paragraph.length() > parentSize) {
                if (current.length() > 0) {
                    chunks.add(current.toString().trim());
                    current = new StringBuilder();
                }
                chunks.addAll(splitLongParagraph(paragraph, parentSize));
            } else if (current.length() + paragraph.length() > parentSize) {
                if (current.length() > 0) {
                    chunks.add(current.toString().trim());
                }
                current = new StringBuilder(paragraph);
            } else {
                if (current.length() > 0) {
                    current.append("\n\n");
                }
                current.append(paragraph);
            }
        }
        if (current.length() > 0) {
            chunks.add(current.toString().trim());
        }
        return chunks;
    }

    private List<String> splitLongParagraph(String paragraph, int parentSize) {
        List<String> chunks = new ArrayList<>();
        List<Segment> sentences = splitSegments(paragraph);
        StringBuilder current = new StringBuilder();
        for (Segment sentence : sentences) {
            if (sentence.length() > parentSize) {
                if (current.length() > 0) {
                    chunks.add(current.toString().trim());
                    current = new StringBuilder();
                }
                chunks.addAll(splitByCharacters(sentence.text(), parentSize));
            } else if (current.length() + sentence.length() > parentSize) {
                if (current.length() > 0) {
                    chunks.add(current.toString().trim());
                }
                current = new StringBuilder(sentence.text());
            } else {
                current.append(sentence.text());
            }
        }
        if (current.length() > 0) {
            chunks.add(current.toString().trim());
        }
        return chunks;
    }

    /**
     * 在父块内按句子边界切子块，并保留 overlap。
     */
    private List<ChildSlice> splitIntoChildrenWithOverlap(String parentText, int childSize, int overlapChars) {
        List<ChildSlice> slices = new ArrayList<>();
        if (parentText == null || parentText.isBlank()) {
            return slices;
        }
        int normalizedOverlap = Math.max(0, Math.min(Math.max(overlapChars, 0), Math.max(1, childSize / 2)));
        List<Segment> segments = splitSegments(parentText);
        int idx = 0;
        while (idx < segments.size()) {
            int end = idx;
            int len = 0;
            while (end < segments.size()) {
                len += segments.get(end).length();
                end++;
                if (len >= childSize) {
                    break;
                }
            }
            if (end == idx) {
                end = idx + 1;
            }
            if (end == idx + 1 && segments.get(idx).length() > childSize) {
                slices.addAll(hardSplitSegment(parentText, segments.get(idx), childSize, normalizedOverlap));
                idx = end;
                continue;
            }

            int charStart = segments.get(idx).start();
            int charEnd = segments.get(end - 1).end();
            slices.add(new ChildSlice(parentText.substring(charStart, charEnd), charStart, charEnd));
            if (end >= segments.size()) {
                break;
            }

            int targetStart = Math.max(charStart + 1, charEnd - normalizedOverlap);
            int nextIdx = end;
            for (int j = idx + 1; j < end; j++) {
                if (segments.get(j).start() >= targetStart) {
                    nextIdx = j;
                    break;
                }
            }
            idx = Math.max(nextIdx, idx + 1);
        }
        return slices;
    }

    private List<ChildSlice> hardSplitSegment(String parentText, Segment segment, int childSize, int overlapChars) {
        List<ChildSlice> slices = new ArrayList<>();
        int start = segment.start();
        while (start < segment.end()) {
            int end = Math.min(start + childSize, segment.end());
            slices.add(new ChildSlice(parentText.substring(start, end), start, end));
            if (end >= segment.end()) {
                break;
            }
            start = Math.max(start + 1, end - overlapChars);
        }
        return slices;
    }

    private List<Segment> splitSegments(String text) {
        List<Segment> segments = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '；' || c == '!' || c == '?' || c == ';') {
                segments.add(new Segment(text.substring(start, i + 1), start, i + 1));
                start = i + 1;
            }
        }
        if (start < text.length()) {
            segments.add(new Segment(text.substring(start), start, text.length()));
        }
        return segments;
    }

    private List<String> splitByCharacters(String text, int size) {
        List<String> chunks = new ArrayList<>();
        for (int i = 0; i < text.length(); i += size) {
            chunks.add(text.substring(i, Math.min(text.length(), i + size)));
        }
        return chunks;
    }

    private List<String> extractCleanPdfPageTexts(PDDocument document) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        List<List<String>> rawPageLines = new ArrayList<>();
        for (int pageNumber = 1; pageNumber <= document.getNumberOfPages(); pageNumber++) {
            stripper.setStartPage(pageNumber);
            stripper.setEndPage(pageNumber);
            rawPageLines.add(splitPdfLines(stripper.getText(document)));
        }
        Map<String, Integer> topLineCounts = collectBoundaryLineCounts(rawPageLines, true);
        Map<String, Integer> bottomLineCounts = collectBoundaryLineCounts(rawPageLines, false);
        int repeatedThreshold = Math.max(2, Math.min(3, document.getNumberOfPages()));
        List<String> cleanedPages = new ArrayList<>(rawPageLines.size());
        for (List<String> pageLines : rawPageLines) {
            List<String> cleanedLines = removePdfBoilerplateLines(
                    pageLines, topLineCounts, bottomLineCounts, repeatedThreshold);
            cleanedPages.add(String.join("\n", cleanedLines).trim());
        }
        return cleanedPages;
    }

    private List<String> splitPdfLines(String pageText) {
        if (pageText == null || pageText.isBlank()) {
            return new ArrayList<>();
        }
        String[] lines = pageText.split("\\R");
        List<String> result = new ArrayList<>(lines.length);
        for (String line : lines) {
            result.add(line == null ? "" : line.strip());
        }
        return result;
    }

    private Map<String, Integer> collectBoundaryLineCounts(List<List<String>> pageLines, boolean topBoundary) {
        Map<String, Integer> counts = new HashMap<>();
        for (List<String> lines : pageLines) {
            List<String> boundaryLines = topBoundary
                    ? firstMeaningfulLines(lines, PDF_BOUNDARY_SCAN_LINES)
                    : lastMeaningfulLines(lines, PDF_BOUNDARY_SCAN_LINES);
            for (String line : boundaryLines) {
                String key = normalizePdfBoundaryLine(line);
                if (key != null) {
                    counts.merge(key, 1, Integer::sum);
                }
            }
        }
        return counts;
    }

    private List<String> firstMeaningfulLines(List<String> lines, int maxCount) {
        List<String> result = new ArrayList<>(maxCount);
        for (String line : lines) {
            if (line == null || line.isBlank()) {
                continue;
            }
            result.add(line);
            if (result.size() >= maxCount) {
                break;
            }
        }
        return result;
    }

    private List<String> lastMeaningfulLines(List<String> lines, int maxCount) {
        List<String> result = new ArrayList<>(maxCount);
        for (int index = lines.size() - 1; index >= 0; index--) {
            String line = lines.get(index);
            if (line == null || line.isBlank()) {
                continue;
            }
            result.add(0, line);
            if (result.size() >= maxCount) {
                break;
            }
        }
        return result;
    }

    private List<String> removePdfBoilerplateLines(List<String> lines, Map<String, Integer> topLineCounts,
                                                   Map<String, Integer> bottomLineCounts, int repeatedThreshold) {
        int start = 0;
        int remainingTopChecks = PDF_BOUNDARY_SCAN_LINES;
        while (start < lines.size() && remainingTopChecks > 0) {
            String line = lines.get(start);
            if (line == null || line.isBlank()) {
                start++;
                continue;
            }
            String key = normalizePdfBoundaryLine(line);
            if (key == null || topLineCounts.getOrDefault(key, 0) < repeatedThreshold) {
                break;
            }
            start++;
            remainingTopChecks--;
        }

        int end = lines.size() - 1;
        int remainingBottomChecks = PDF_BOUNDARY_SCAN_LINES;
        while (end >= start && remainingBottomChecks > 0) {
            String line = lines.get(end);
            if (line == null || line.isBlank()) {
                end--;
                continue;
            }
            String key = normalizePdfBoundaryLine(line);
            if (key == null || bottomLineCounts.getOrDefault(key, 0) < repeatedThreshold) {
                break;
            }
            end--;
            remainingBottomChecks--;
        }

        List<String> cleanedLines = new ArrayList<>();
        for (int index = start; index <= end; index++) {
            cleanedLines.add(lines.get(index));
        }
        return cleanedLines;
    }

    private String normalizePdfBoundaryLine(String line) {
        if (line == null) {
            return null;
        }
        String normalized = Normalizer.normalize(line, Normalizer.Form.NFKC)
                .replace('\u00A0', ' ')
                .replaceAll("\\s+", " ")
                .replaceAll("\\d+", "#")
                .trim()
                .toLowerCase(Locale.ROOT);
        if (normalized.length() < PDF_BOILERPLATE_MIN_LENGTH || normalized.length() > PDF_BOILERPLATE_MAX_LENGTH) {
            return null;
        }
        return normalized;
    }

    private boolean isPdfDocument(BufferedInputStream stream) throws IOException {
        stream.mark(bufferSize);
        byte[] header = stream.readNBytes(5);
        stream.reset();
        return header.length == 5 && "%PDF-".equals(new String(header, StandardCharsets.US_ASCII));
    }

    private String buildAnchorText(String chunk) {
        if (chunk == null || chunk.isBlank()) {
            return null;
        }
        String normalized = chunk.replaceAll("\\s+", " ").trim();
        int maxLength = 120;
        if (normalized.length() <= maxLength) {
            return normalized;
        }
        return normalized.substring(0, maxLength) + "…";
    }

    private String deriveSectionPath(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        List<String> headings = new ArrayList<>();
        for (String line : text.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) {
                String heading = trimmed.replaceFirst("^#{1,6}\\s*", "").trim();
                if (!heading.isBlank()) {
                    headings.add(heading);
                }
            }
        }
        return headings.isEmpty() ? null : String.join(" > ", headings);
    }

    private String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    public record EmbeddingEstimate(long estimatedTokens, int estimatedChunkCount) {
    }

    private record ChildSlice(String text, int start, int end) {
    }

    private record Segment(String text, int start, int end) {
        int length() {
            return end - start;
        }
    }
}
