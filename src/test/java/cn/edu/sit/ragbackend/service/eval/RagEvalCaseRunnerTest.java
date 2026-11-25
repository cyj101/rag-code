package cn.edu.sit.ragbackend.service.eval;

import cn.edu.sit.ragbackend.entity.SearchResult;
import cn.edu.sit.ragbackend.service.HybridSearchService;
import cn.edu.sit.ragbackend.service.LlmProviderRouter;
import cn.edu.sit.ragbackend.service.RagContextAssembler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RagEvalCaseRunnerTest {

    @Mock
    private HybridSearchService hybridSearchService;

    @Mock
    private LlmProviderRouter llmProviderRouter;

    @Mock
    private RagContextAssembler contextAssembler;

    @Test
    void generatesAnswersAndClassifiesSuccessfulCases() {
        EvalCase evalCase = new EvalCase(
                "q1",
                "fact",
                "问题",
                List.of("policy.md"),
                List.of("正确事实"),
                List.of(),
                "正确事实",
                List.of("正确事实"),
                false,
                "test"
        );
        SearchResult hit = new SearchResult(
                "md5", 1, "正确事实", 1.0,
                "1", "org", false, "policy.md",
                null, "正确事实", "HYBRID", "正确事实"
        );
        when(hybridSearchService.searchWithPermission(
                eq("问题"), eq("1"), eq(RagEvalCaseRunner.EVAL_REQUESTER_ID), eq(5)
        )).thenReturn(List.of(hit));
        when(contextAssembler.assemble(anyList())).thenReturn(new RagContextAssembler.Assembly(
                "[1] (policy.md) 正确事实",
                List.of(new RagContextAssembler.AssemblyItem(1, hit, "正确事实", "policy.md", null))
        ));
        when(llmProviderRouter.completeRag(
                eq(RagEvalCaseRunner.EVAL_REQUESTER_ID), eq("问题"), anyString(), anyInt()
        )).thenReturn(new LlmProviderRouter.CompletionResult("正确事实 (来源#1: policy.md)", 10, 12, "generator"));
        when(llmProviderRouter.completeMessages(
                eq(RagEvalCaseRunner.EVAL_REQUESTER_ID), anyList(), anyInt(), anyDouble()
        )).thenReturn(new LlmProviderRouter.CompletionResult(
                "{\"score\":5,\"correct\":true,\"reason\":\"完全正确\"}",
                20, 8, "judge"
        ));

        RagEvalCaseRunner.CaseOutcome outcome =
                new RagEvalCaseRunner(hybridSearchService, llmProviderRouter, contextAssembler, new ObjectMapper())
                        .run(evalCase, "1", 5);

        assertTrue(outcome.result().retrievalHit());
        assertEquals(1, outcome.result().goldRank());
        assertEquals("OK", outcome.result().diagnosis());
        assertEquals(5, outcome.result().judgeScore());
        assertNull(outcome.result().error());
        assertEquals(1d, outcome.result().citations().precision());
        assertEquals(1d, outcome.result().citations().coverage());
        assertEquals("generator", outcome.generatorModel());
        assertEquals("judge", outcome.judgeModel());
    }
}
