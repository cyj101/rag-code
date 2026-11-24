package cn.edu.sit.ragbackend.service.eval;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EvalDiagnosisTest {

    @Test
    void classifiesRetrievalAndGenerationFailuresInPriorityOrder() {
        JudgeVerdict correct = new JudgeVerdict(5, true, "ok", "{}", false);
        JudgeVerdict incorrect = new JudgeVerdict(1, false, "wrong", "{}", false);

        assertEquals(EvalDiagnosis.RETRIEVAL_MISS, EvalDiagnosis.classify(false, false, null));
        assertEquals(EvalDiagnosis.MISS_BUT_CORRECT, EvalDiagnosis.classify(false, true, correct));
        assertEquals(EvalDiagnosis.GENERATION_FAILED, EvalDiagnosis.classify(true, false, null));
        assertEquals(EvalDiagnosis.JUDGE_FAILED,
                EvalDiagnosis.classify(true, true, JudgeVerdict.failed("bad", "parse failed")));
        assertEquals(EvalDiagnosis.NOT_LABELED, EvalDiagnosis.classify(null, true, correct));
        assertEquals(EvalDiagnosis.OK, EvalDiagnosis.classify(true, true, correct));
        assertEquals(EvalDiagnosis.PROMPT_OR_MODEL, EvalDiagnosis.classify(true, true, incorrect));
    }
}
