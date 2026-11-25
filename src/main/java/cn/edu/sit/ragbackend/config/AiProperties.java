package cn.edu.sit.ragbackend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 全局 AI 相关配置，包含 Prompt 模板和生成参数。
 */
@Component
@ConfigurationProperties(prefix = "ai")
@Data
public class AiProperties {

    private Prompt prompt = new Prompt();
    private Generation generation = new Generation();
    private QueryRewrite queryRewrite = new QueryRewrite();

    @Data
    public static class Prompt {
        /** 规则文案 */
        private String rules;
        /** 引用开始分隔符 */
        private String refStart;
        /** 引用结束分隔符 */
        private String refEnd;
        /** 无检索结果时的占位文案 */
        private String noResultText;
        /** 单条上下文条目的最大字符数（父块扩展后的截断上限） */
        private Integer maxContextItemChars = 2000;
        /** 全部上下文条目的最大字符数预算 */
        private Integer maxContextTotalChars = 8000;
    }

    @Data
    public static class Generation {
        /** 采样温度 */
        private Double temperature = 0.3;
        /** 最大输出 tokens */
        private Integer maxTokens = 2000;
        /** nucleus top-p */
        private Double topP = 0.9;
    }

    @Data
    public static class QueryRewrite {
        /** 是否启用历史感知查询改写和关键词扩展 */
        private Boolean enabled = true;
        /** 单次查询改写的最长等待时间 */
        private Integer timeoutMs = 1500;
        /** 送入改写 Prompt 的最近历史消息数 */
        private Integer maxHistoryMessages = 6;
        /** 送入改写 Prompt 的历史文本总字符预算 */
        private Integer maxHistoryChars = 1600;
        /** 每个查询变体的最大字符数 */
        private Integer maxQueryChars = 240;
        /** 查询改写模型的最大输出 Token */
        private Integer maxOutputTokens = 240;
        /** 本地关键词扩展保留的最大词数 */
        private Integer maxKeywordTerms = 8;
    }
}
