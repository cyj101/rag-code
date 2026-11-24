package cn.edu.sit.ragbackend.service.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JudgeOutputParserTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void parsesJsonInsideCodeFence() {
        JudgeVerdict verdict = JudgeOutputParser.parse(
                "```json\n{\"score\":4,\"correct\":true,\"reason\":\"核心事实正确\"}\n```",
                objectMapper
        );

        assertFalse(verdict.parseFailed());
        assertEquals(4, verdict.score());
        assertTrue(verdict.correct());
        assertEquals("核心事实正确", verdict.reason());
    }

    @Test
    void rejectsMalformedOutput() {
        JudgeVerdict verdict = JudgeOutputParser.parse(
                "{\"score\":8,\"reason\":\"invalid\"}",
                objectMapper
        );

        assertTrue(verdict.parseFailed());
        assertNull(verdict.score());
        assertNull(verdict.correct());
    }
}
