package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.config.AiProperties;
import cn.edu.sit.ragbackend.entity.SearchResult;
import cn.edu.sit.ragbackend.model.DocumentParentChunk;
import cn.edu.sit.ragbackend.repository.DocumentParentChunkRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一的上下文装配器：在线聊天与 Eval V3 共用同一套预算与顺序。
 * <p>
 * 步骤：召回子块 → 按 parentId 去重 → 扩展父块正文 → 保持检索顺序 → 按字符预算裁剪。
 * 检索指标仍按子块计算；只有生成与评委使用父块上下文。
 */
@Component
public class RagContextAssembler {

    private static final Logger logger = LoggerFactory.getLogger(RagContextAssembler.class);

    private final DocumentParentChunkRepository parentChunkRepository;
    private final AiProperties aiProperties;

    public RagContextAssembler(DocumentParentChunkRepository parentChunkRepository,
                               AiProperties aiProperties) {
        this.parentChunkRepository = parentChunkRepository;
        this.aiProperties = aiProperties;
    }

    public Assembly assemble(List<SearchResult> results) {
        List<AssemblyItem> items = new ArrayList<>();
        if (results == null || results.isEmpty()) {
            return new Assembly("", items);
        }

        int maxItemChars = aiProperties.getPrompt().getMaxContextItemChars() != null
                ? aiProperties.getPrompt().getMaxContextItemChars()
                : 2000;
        int maxTotalChars = aiProperties.getPrompt().getMaxContextTotalChars() != null
                ? aiProperties.getPrompt().getMaxContextTotalChars()
                : 8000;

        Map<String, SearchResult> unique = new LinkedHashMap<>();
        for (SearchResult result : results) {
            unique.putIfAbsent(dedupKey(result), result);
        }

        StringBuilder context = new StringBuilder();
        int number = 0;
        int usedChars = 0;
        for (SearchResult child : unique.values()) {
            number++;
            String text = expandParentText(child);
            String itemText = trimToChars(text, maxItemChars);
            boolean isFirst = items.isEmpty();
            int projected = usedChars + itemText.length();
            if (!isFirst && maxTotalChars > 0 && projected > maxTotalChars) {
                break;
            }

            String fileName = child.getFileName() == null ? "unknown" : child.getFileName();
            if (child.getPageNumber() != null && child.getPageNumber() > 0) {
                context.append('[').append(number).append("] (")
                        .append(fileName).append(" | 第").append(child.getPageNumber()).append("页) ")
                        .append(itemText).append('\n');
            } else {
                context.append('[').append(number).append("] (")
                        .append(fileName).append(") ").append(itemText).append('\n');
            }
            items.add(new AssemblyItem(number, child, itemText, fileName, child.getPageNumber()));
            usedChars = projected;
        }

        return new Assembly(context.toString().trim(), items);
    }

    /**
     * 去重键：同一父块的多个命中子块归并为一条上下文。
     */
    public static String dedupKey(SearchResult result) {
        if (result.getParentId() != null && !result.getParentId().isBlank()) {
            return "parent:" + result.getParentId();
        }
        String instance = result.getDocumentInstanceId() != null
                ? result.getDocumentInstanceId()
                : result.getFileMd5();
        return "child:" + instance + ":" + result.getChunkId();
    }

    private String expandParentText(SearchResult child) {
        if (child.getParentId() == null || child.getParentId().isBlank()) {
            return fallbackText(child);
        }
        try {
            Long parentId = Long.parseLong(child.getParentId());
            return parentChunkRepository.findById(parentId)
                    .map(DocumentParentChunk::getText)
                    .filter(text -> text != null && !text.isBlank())
                    .orElseGet(() -> fallbackText(child));
        } catch (NumberFormatException e) {
            logger.warn("非法 parentId: {}", child.getParentId());
            return fallbackText(child);
        }
    }

    private String fallbackText(SearchResult child) {
        return child.getTextContent() == null ? "" : child.getTextContent();
    }

    private String trimToChars(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars) + "…";
    }

    public record AssemblyItem(int number, SearchResult child, String text, String fileName, Integer pageNumber) {
    }

    public record Assembly(String context, List<AssemblyItem> items) {
    }
}
