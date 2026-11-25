package cn.edu.sit.ragbackend.service.eval;

import java.util.List;
import java.util.Map;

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
        String whyHard,
        List<Map<String, String>> history
) {
    public EvalCase(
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
        this(
                id, category, question, goldFiles, goldSnippets, negativeSnippets,
                referenceAnswer, mustInclude, unanswerable, whyHard, List.of()
        );
    }

    public EvalCase {
        goldFiles = goldFiles == null ? List.of() : List.copyOf(goldFiles);
        goldSnippets = goldSnippets == null ? List.of() : List.copyOf(goldSnippets);
        negativeSnippets = negativeSnippets == null ? List.of() : List.copyOf(negativeSnippets);
        mustInclude = mustInclude == null ? List.of() : List.copyOf(mustInclude);
        history = history == null
                ? List.of()
                : history.stream()
                .filter(message -> message != null)
                .map(Map::copyOf)
                .toList();
    }

    public boolean hasGoldEvidence() {
        return !goldSnippets.isEmpty();
    }
}
