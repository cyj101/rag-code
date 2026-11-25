package cn.edu.sit.ragbackend.service.eval;

import cn.edu.sit.ragbackend.entity.SearchResult;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class RetrievalMetrics {

    private RetrievalMetrics() {
    }

    public static int firstGoldRank(List<SearchResult> results, EvalCase evalCase, int topK) {
        int limit = Math.min(results == null ? 0 : results.size(), Math.max(topK, 0));
        for (int i = 0; i < limit; i++) {
            if (isGold(results.get(i), evalCase)) {
                return i + 1;
            }
        }
        return 0;
    }

    public static int firstNegativeRank(List<SearchResult> results, EvalCase evalCase, int topK) {
        int limit = Math.min(results == null ? 0 : results.size(), Math.max(topK, 0));
        List<String> snippets = evalCase.negativeSnippets().stream()
                .map(RetrievalMetrics::normalize)
                .filter(value -> !value.isBlank())
                .toList();
        if (snippets.isEmpty()) {
            return 0;
        }
        for (int i = 0; i < limit; i++) {
            String text = normalize(results.get(i).getTextContent());
            if (snippets.stream().anyMatch(text::contains)) {
                return i + 1;
            }
        }
        return 0;
    }

    public static double evidenceRecall(List<SearchResult> results, EvalCase evalCase, int topK) {
        if (evalCase.goldSnippets().isEmpty() || results == null || results.isEmpty()) {
            return 0d;
        }
        int limit = Math.min(results.size(), Math.max(topK, 0));
        Set<String> found = new HashSet<>();
        for (int i = 0; i < limit; i++) {
            String text = normalize(results.get(i).getTextContent());
            for (String snippet : evalCase.goldSnippets()) {
                if (text.contains(normalize(snippet))) {
                    found.add(snippet);
                }
            }
        }
        return (double) found.size() / evalCase.goldSnippets().size();
    }

    public static double ndcg(List<SearchResult> results, EvalCase evalCase, int topK) {
        if (results == null || evalCase.goldSnippets().isEmpty()) {
            return 0d;
        }
        int limit = Math.min(results.size(), Math.max(topK, 0));
        Set<String> discovered = new HashSet<>();
        double dcg = 0d;
        for (int index = 0; index < limit; index++) {
            String text = normalize(results.get(index).getTextContent());
            int newEvidence = 0;
            for (String snippet : evalCase.goldSnippets()) {
                String normalizedSnippet = normalize(snippet);
                if (!normalizedSnippet.isBlank()
                        && text.contains(normalizedSnippet)
                        && discovered.add(normalizedSnippet)) {
                    newEvidence = 1;
                }
            }
            if (newEvidence > 0) {
                dcg += 1d / (Math.log(index + 2) / Math.log(2));
            }
        }
        int idealCount = Math.min(evalCase.goldSnippets().size(), Math.max(topK, 0));
        double idcg = 0d;
        for (int index = 1; index <= idealCount; index++) {
            idcg += 1d / (Math.log(index + 1) / Math.log(2));
        }
        return idcg == 0d ? 0d : dcg / idcg;
    }

    public static boolean isGold(SearchResult result, EvalCase evalCase) {
        if (result == null || evalCase.goldSnippets().isEmpty()) {
            return false;
        }
        if (!evalCase.goldFiles().isEmpty()) {
            String expectedName = normalizeFileName(result.getFileName());
            boolean fileMatches = evalCase.goldFiles().stream()
                    .map(RetrievalMetrics::normalizeFileName)
                    .anyMatch(expectedName::equals);
            if (!fileMatches) {
                return false;
            }
        }
        String text = normalize(result.getTextContent());
        return evalCase.goldSnippets().stream()
                .map(RetrievalMetrics::normalize)
                .anyMatch(text::contains);
    }

    public static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
                .replaceAll("\\s+", "")
                .toLowerCase(Locale.ROOT);
    }

    private static String normalizeFileName(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
