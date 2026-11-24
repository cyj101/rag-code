package cn.edu.sit.ragbackend.service.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public final class JudgeOutputParser {

    private JudgeOutputParser() {
    }

    public static JudgeVerdict parse(String rawOutput, ObjectMapper objectMapper) {
        if (rawOutput == null || rawOutput.isBlank()) {
            return JudgeVerdict.failed(rawOutput, "评委返回空内容");
        }
        String candidate = rawOutput.trim();
        int start = candidate.indexOf('{');
        int end = candidate.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return JudgeVerdict.failed(rawOutput, "评委输出不包含 JSON 对象");
        }
        try {
            JsonNode node = objectMapper.readTree(candidate.substring(start, end + 1));
            int score = node.path("score").asInt(-1);
            if (score < 1 || score > 5 || !node.has("correct")) {
                return JudgeVerdict.failed(rawOutput, "评委 JSON 缺少合法 score/correct");
            }
            String reason = node.path("reason").asText("").trim();
            return new JudgeVerdict(score, node.path("correct").asBoolean(false), reason, rawOutput, false);
        } catch (Exception exception) {
            return JudgeVerdict.failed(rawOutput, "评委 JSON 解析失败: " + exception.getMessage());
        }
    }
}
