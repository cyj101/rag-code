package cn.edu.sit.ragbackend.service.eval;

public enum EvalDiagnosis {
    OK,
    RETRIEVAL_MISS,
    PROMPT_OR_MODEL,
    MISS_BUT_CORRECT,
    GENERATION_FAILED,
    JUDGE_FAILED,
    RETRIEVAL_FAILED,
    NOT_LABELED;

    public static EvalDiagnosis classify(Boolean retrievalHit, boolean answered, JudgeVerdict verdict) {
        boolean judged = verdict != null && !verdict.parseFailed();
        if (Boolean.FALSE.equals(retrievalHit)) {
            return judged && Boolean.TRUE.equals(verdict.correct())
                    ? MISS_BUT_CORRECT
                    : RETRIEVAL_MISS;
        }
        if (!answered) {
            return GENERATION_FAILED;
        }
        if (!judged) {
            return JUDGE_FAILED;
        }
        if (retrievalHit == null) {
            return NOT_LABELED;
        }
        return Boolean.TRUE.equals(verdict.correct()) ? OK : PROMPT_OR_MODEL;
    }
}
