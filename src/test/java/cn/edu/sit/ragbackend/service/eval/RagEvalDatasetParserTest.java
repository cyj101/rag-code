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
}
