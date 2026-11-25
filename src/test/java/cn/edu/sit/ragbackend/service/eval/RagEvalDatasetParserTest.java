package cn.edu.sit.ragbackend.service.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RagEvalDatasetParserTest {

    @TempDir
    Path tempDir;

    @Test
    void parsesCurrentDatasetSchemaAndSkipsComments() throws Exception {
        Path dataset = tempDir.resolve("eval.jsonl");
        Files.writeString(dataset, """
                # comment
                {"id":"q1","category":"fact","question":"问题1","gold_files":["a.md"],"gold_snippets":["证据"],"expected_answer":"答案","must_include":["要点"],"unanswerable":false}
                {"id":"q2","category":"unanswerable","question":"问题2","expected_answer":"暂无相关信息","unanswerable":true}
                """);

        List<EvalCase> cases = new RagEvalDatasetParser(new ObjectMapper()).parse(dataset, 10);

        assertEquals(2, cases.size());
        assertEquals("q1", cases.get(0).id());
        assertEquals(List.of("证据"), cases.get(0).goldSnippets());
        assertFalse(cases.get(0).unanswerable());
        assertTrue(cases.get(1).unanswerable());
    }

    @Test
    void expandsMultiTurnScenariosAndCarriesPreviousTurnsAsHistory() throws Exception {
        Path dataset = tempDir.resolve("multi-turn.jsonl");
        Files.writeString(dataset,
                "{\"id\":\"m1\",\"topic\":\"refund\",\"turns\":["
                        + "{\"id\":\"m1-t1\",\"question\":\"签收后能退货吗？\","
                        + "\"gold_files\":[\"refund.md\"],\"gold_snippets\":[\"签收后7天内可退货。\"]},"
                        + "{\"id\":\"m1-t2\",\"question\":\"那超过七天呢？\","
                        + "\"gold_files\":[\"refund.md\"],"
                        + "\"gold_snippets\":[\"超过7天原则上不支持无理由退货。\"],"
                        + "\"requires_query_expansion\":true}]}\n");

        List<EvalCase> cases = new RagEvalDatasetParser(new ObjectMapper()).parse(dataset, 10);

        assertEquals(2, cases.size());
        assertEquals("m1-t1", cases.get(0).id());
        assertTrue(cases.get(0).history().isEmpty());
        assertEquals("m1-t2", cases.get(1).id());
        assertEquals(2, cases.get(1).history().size());
        assertEquals("签收后能退货吗？", cases.get(1).history().get(0).get("content"));
        assertTrue(cases.get(1).history().get(1).get("content").contains("签收后7天内可退货"));
        assertEquals("multi_turn_refund", cases.get(1).category());
    }
}
