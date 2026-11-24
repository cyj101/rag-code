package cn.edu.sit.ragbackend.service.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class HumanReviewService {

    private final RagEvalService evalService;
    private final ObjectMapper objectMapper;

    public HumanReviewService(RagEvalService evalService, ObjectMapper objectMapper) {
        this.evalService = evalService;
        this.objectMapper = objectMapper;
    }

    public synchronized HumanReviewSummary submit(
            String runId,
            List<HumanReviewRequest> requests
    ) {
        EvalReport report = evalService.getReport(runId);
        Path reportPath = evalService.getReportPath(runId);
        Map<String, EvalCaseResult> casesById = report.cases().stream()
                .collect(Collectors.toMap(EvalCaseResult::id, item -> item));
        Map<String, HumanReviewEntry> reviews = loadEntries(reportPath);
        if (requests == null || requests.isEmpty()) {
            throw new IllegalArgumentException("人工复核列表不能为空");
        }
        for (HumanReviewRequest request : requests) {
            if (request == null || request.caseId() == null || !casesById.containsKey(request.caseId())) {
                throw new IllegalArgumentException("人工复核包含未知 caseId");
            }
            if (request.correct() == null) {
                throw new IllegalArgumentException("人工复核必须填写 correct");
            }
            if (request.score() != null && (request.score() < 1 || request.score() > 5)) {
                throw new IllegalArgumentException("人工复核 score 必须为 1-5");
            }
            reviews.put(request.caseId(), new HumanReviewEntry(
                    request.caseId(),
                    request.correct(),
                    request.score(),
                    request.note(),
                    LocalDateTime.now()
            ));
        }
        HumanReviewStore store = new HumanReviewStore(
                runId,
                List.copyOf(reviews.values()),
                calculateSummary(runId, report.cases(), reviews.values())
        );
        try {
            Files.createDirectories(reportPath.getParent());
            objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValue(reviewPath(reportPath).toFile(), store);
        } catch (Exception exception) {
            throw new RuntimeException("保存人工复核失败: " + exception.getMessage(), exception);
        }
        return store.summary();
    }

    public HumanReviewSummary get(String runId) {
        EvalReport report = evalService.getReport(runId);
        Path reportPath = evalService.getReportPath(runId);
        Map<String, HumanReviewEntry> reviews = loadEntries(reportPath);
        return calculateSummary(runId, report.cases(), reviews.values());
    }

    private HumanReviewSummary calculateSummary(
            String runId,
            List<EvalCaseResult> cases,
            Iterable<HumanReviewEntry> reviews
    ) {
        Map<String, HumanReviewEntry> byId = new LinkedHashMap<>();
        for (HumanReviewEntry review : reviews) {
            byId.put(review.caseId(), review);
        }
        int compared = 0;
        int agreed = 0;
        int bothCorrect = 0;
        int bothIncorrect = 0;
        int humanCorrectOnly = 0;
        int judgeCorrectOnly = 0;
        double scoreDifferenceSum = 0d;
        int scorePairs = 0;
        List<String> disagreements = new ArrayList<>();
        for (EvalCaseResult evalCase : cases) {
            HumanReviewEntry review = byId.get(evalCase.id());
            if (review == null) {
                continue;
            }
            if (review.correct() != null && evalCase.judgeCorrect() != null) {
                compared++;
                boolean same = review.correct().equals(evalCase.judgeCorrect());
                if (same) {
                    agreed++;
                    if (review.correct()) {
                        bothCorrect++;
                    } else {
                        bothIncorrect++;
                    }
                } else {
                    disagreements.add(evalCase.id());
                    if (review.correct()) {
                        humanCorrectOnly++;
                    } else {
                        judgeCorrectOnly++;
                    }
                }
            }
            if (review.score() != null && evalCase.judgeScore() != null) {
                scorePairs++;
                scoreDifferenceSum += Math.abs(review.score() - evalCase.judgeScore());
            }
        }
        Double agreementRate = compared == 0 ? null : (double) agreed / compared;
        Double kappa = cohenKappa(
                compared,
                bothCorrect,
                bothIncorrect,
                humanCorrectOnly,
                judgeCorrectOnly
        );
        String status;
        if (compared < 5) {
            status = "INSUFFICIENT_SAMPLE";
        } else if ((agreementRate != null && agreementRate < 0.8)
                || (kappa != null && kappa < 0.4)) {
            status = "NEEDS_RECALIBRATION";
        } else {
            status = "OK";
        }
        return new HumanReviewSummary(
                runId,
                byId.size(),
                compared,
                agreementRate,
                kappa,
                scorePairs == 0 ? null : scoreDifferenceSum / scorePairs,
                disagreements,
                status
        );
    }

    static Double cohenKappa(
            int total,
            int bothCorrect,
            int bothIncorrect,
            int humanCorrectOnly,
            int judgeCorrectOnly
    ) {
        if (total <= 0) {
            return null;
        }
        double observed = (double) (bothCorrect + bothIncorrect) / total;
        double humanPositive = (double) (bothCorrect + humanCorrectOnly) / total;
        double judgePositive = (double) (bothCorrect + judgeCorrectOnly) / total;
        double humanNegative = 1d - humanPositive;
        double judgeNegative = 1d - judgePositive;
        double expected = humanPositive * judgePositive + humanNegative * judgeNegative;
        if (Math.abs(1d - expected) < 1e-12) {
            return null;
        }
        return (observed - expected) / (1d - expected);
    }

    private Map<String, HumanReviewEntry> loadEntries(Path reportPath) {
        Path path = reviewPath(reportPath);
        if (!Files.isRegularFile(path)) {
            return new LinkedHashMap<>();
        }
        try {
            HumanReviewStore store = objectMapper.readValue(path.toFile(), HumanReviewStore.class);
            Map<String, HumanReviewEntry> entries = new LinkedHashMap<>();
            for (HumanReviewEntry entry : store.reviews()) {
                entries.put(entry.caseId(), entry);
            }
            return entries;
        } catch (Exception exception) {
            throw new RuntimeException("读取人工复核失败: " + exception.getMessage(), exception);
        }
    }

    private Path reviewPath(Path reportPath) {
        return Path.of(reportPath + ".human-reviews.json");
    }

    public record HumanReviewRequest(
            String caseId,
            Boolean correct,
            Integer score,
            String note
    ) {
    }

    public record HumanReviewEntry(
            String caseId,
            Boolean correct,
            Integer score,
            String note,
            LocalDateTime reviewedAt
    ) {
    }

    public record HumanReviewSummary(
            String runId,
            int reviewedCases,
            int comparableCases,
            Double agreementRate,
            Double cohenKappa,
            Double meanAbsoluteScoreDifference,
            List<String> disagreementCaseIds,
            String status
    ) {
    }

    private record HumanReviewStore(
            String runId,
            List<HumanReviewEntry> reviews,
            HumanReviewSummary summary
    ) {
    }
}
