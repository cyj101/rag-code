package cn.edu.sit.ragbackend.service.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class RagEvalDatasetParser {

    private final ObjectMapper objectMapper;

    public RagEvalDatasetParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public List<EvalCase> parse(Path path, int maxCases) throws IOException {
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        List<EvalCase> cases = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (int index = 0; index < lines.size(); index++) {
            String line = stripBom(lines.get(index)).trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) {
                continue;
            }
            if (cases.size() >= maxCases) {
                throw new IllegalArgumentException("评测题超过上限: " + maxCases);
            }
            EvalCase evalCase = parseLine(line, index + 1);
            if (!ids.add(evalCase.id())) {
                throw new IllegalArgumentException("第 " + (index + 1) + " 行存在重复 id: " + evalCase.id());
            }
            cases.add(evalCase);
        }
        if (cases.isEmpty()) {
            throw new IllegalArgumentException("评测集为空");
        }
        return cases;
    }

    private EvalCase parseLine(String line, int lineNumber) {
        try {
            JsonNode node = objectMapper.readTree(line);
            String id = requiredText(node, List.of("id"), lineNumber);
            String question = requiredText(node, List.of("question"), lineNumber);
            String answer = requiredText(node, List.of("expected_answer", "referenceAnswer"), lineNumber);
            boolean unanswerable = node.path("unanswerable").asBoolean(false);
            List<String> goldFiles = strings(node, "gold_files", "expectedFileNames");
            List<String> goldSnippets = strings(node, "gold_snippets", "expectedEvidence");
            if (!unanswerable && (goldFiles.isEmpty() || goldSnippets.isEmpty())) {
                throw new IllegalArgumentException("有答案题必须包含 gold_files 和 gold_snippets");
            }
            String category = text(node, "category");
            if (category == null) {
                category = id.contains("-") ? id.substring(0, id.indexOf('-')) : "unknown";
            }
            return new EvalCase(
                    id,
                    category,
                    question,
                    goldFiles,
                    goldSnippets,
                    strings(node, "negative_snippets"),
                    answer,
                    strings(node, "must_include"),
                    unanswerable,
                    text(node, "why_hard")
            );
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "第 " + lineNumber + " 行解析失败: " + exception.getMessage(),
                    exception
            );
        }
    }

    private String requiredText(JsonNode node, List<String> fields, int lineNumber) {
        for (String field : fields) {
            String value = text(node, field);
            if (value != null) {
                return value;
            }
        }
        throw new IllegalArgumentException(
                "第 " + lineNumber + " 行缺少字段: " + String.join("/", fields)
        );
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText("").trim();
        return text.isEmpty() ? null : text;
    }

    private List<String> strings(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value == null || value.isNull()) {
                continue;
            }
            List<String> result = new ArrayList<>();
            if (value.isTextual()) {
                if (!value.asText().isBlank()) {
                    result.add(value.asText().trim());
                }
            } else if (value.isArray()) {
                for (JsonNode item : value) {
                    String text = item.asText("").trim();
                    if (!text.isEmpty()) {
                        result.add(text);
                    }
                }
            }
            return List.copyOf(result);
        }
        return List.of();
    }

    private String stripBom(String value) {
        return value.startsWith("\uFEFF") ? value.substring(1) : value;
    }
}
