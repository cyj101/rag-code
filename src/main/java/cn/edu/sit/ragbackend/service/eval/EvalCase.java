package cn.edu.sit.ragbackend.service.eval;

import java.util.List;

public record EvalCase(
        String id,
        String category,
        String question,
        List<String> goldFiles,
        List<String> goldSnippets,
        List<String> negativeSnippets,
        String referenceAnswer,
        List<String> mustInclude,
        boolean unanswerable,
        String whyHard
) {
    public EvalCase {
        goldFiles = goldFiles == null ? List.of() : List.copyOf(goldFiles);
        goldSnippets = goldSnippets == null ? List.of() : List.copyOf(goldSnippets);
        negativeSnippets = negativeSnippets == null ? List.of() : List.copyOf(negativeSnippets);
        mustInclude = mustInclude == null ? List.of() : List.copyOf(mustInclude);
    }

    public boolean hasGoldEvidence() {
        return !goldSnippets.isEmpty();
    }
}
