package cn.edu.sit.ragbackend.service.eval;

public record JudgeVerdict(
        Integer score,
        Boolean correct,
        String reason,
        String rawOutput,
        boolean parseFailed
) {
    public static JudgeVerdict failed(String rawOutput, String reason) {
        return new JudgeVerdict(null, null, reason, rawOutput, true);
    }
}
