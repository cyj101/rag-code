package cn.edu.sit.ragbackend.service.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class RagEvalService {

    private static final Logger logger = LoggerFactory.getLogger(RagEvalService.class);
    private static final int MAX_RUNS_RETAINED = 20;

    private final RagEvalDatasetParser datasetParser;
    private final RagEvalCaseRunner caseRunner;
    private final ThreadPoolTaskExecutor executor;
    private final ObjectMapper objectMapper;
    private final Map<String, RunState> runs = new ConcurrentHashMap<>();

    @Value("${eval.max-cases:50}")
    private int maxCases;

    @Value("${eval.max-top-k:10}")
    private int maxTopK;

    @Value("${eval.output-dir:eval-reports}")
    private String outputDir;

    private volatile String activeRunId;

    public RagEvalService(RagEvalDatasetParser datasetParser,
                          RagEvalCaseRunner caseRunner,
                          @Qualifier("ragEvalExecutor") ThreadPoolTaskExecutor executor,
                          ObjectMapper objectMapper) {
        this.datasetParser = datasetParser;
        this.caseRunner = caseRunner;
        this.executor = executor;
        this.objectMapper = objectMapper;
    }

    public synchronized EvalRunView start(String datasetPath,
                                          Integer topK,
                                          String label,
                                          String adminUserId) {
        if (activeRunId != null) {
            throw new IllegalStateException("已有评测任务运行中: " + activeRunId);
        }
        int normalizedTopK = Math.max(1, Math.min(
                topK == null ? 5 : topK,
                Math.max(maxTopK, 1)
        ));
        Path projectRoot = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        Path resolvedDataset = resolveDatasetPath(projectRoot, datasetPath);
        List<EvalCase> cases;
        try {
            cases = datasetParser.parse(resolvedDataset, maxCases);
        } catch (Exception exception) {
            throw new IllegalArgumentException("评测集加载失败: " + exception.getMessage(), exception);
        }

        String runId = "eval-" + LocalDateTime.now().toString().replace(":", "").replace(".", "-")
                + "-" + UUID.randomUUID().toString().substring(0, 8);
        RunState state = new RunState(
                runId,
                label == null || label.isBlank() ? runId : label.trim(),
                resolvedDataset.toString(),
                normalizedTopK,
                adminUserId,
                cases.size()
        );
        runs.put(runId, state);
        activeRunId = runId;
        trimRuns();
        executor.execute(() -> execute(state, resolvedDataset, cases));
        return state.view();
    }

    public List<EvalRunView> listRuns() {
        return runs.values().stream()
                .sorted(Comparator.comparing((RunState state) -> state.startedAt).reversed())
                .map(RunState::view)
                .toList();
    }

    public EvalRunView getRun(String runId) {
        return requireRun(runId).view();
    }

    public EvalReport getReport(String runId) {
        RunState state = requireRun(runId);
        if (state.report == null) {
            throw new IllegalStateException("评测报告尚未生成: " + runId);
        }
        return state.report;
    }

    public Path getReportPath(String runId) {
        RunState state = requireRun(runId);
        if (state.reportPath == null) {
            throw new IllegalStateException("评测报告尚未生成: " + runId);
        }
        return state.reportPath;
    }

    private void execute(RunState state, Path datasetPath, List<EvalCase> cases) {
        state.markRunning();
        List<EvalCaseResult> results = new ArrayList<>(cases.size());
        Set<String> generatorModels = new LinkedHashSet<>();
        Set<String> judgeModels = new LinkedHashSet<>();
        try {
            for (EvalCase evalCase : cases) {
                RagEvalCaseRunner.CaseOutcome outcome =
                        caseRunner.run(evalCase, state.adminUserId, state.topK);
                results.add(outcome.result());
                if (outcome.generatorModel() != null) {
                    generatorModels.add(outcome.generatorModel());
                }
                if (outcome.judgeModel() != null) {
                    judgeModels.add(outcome.judgeModel());
                }
                state.recordCompleted(outcome.result());
            }

            LocalDateTime finishedAt = LocalDateTime.now();
            EvalReport.RunInfo runInfo = new EvalReport.RunInfo(
                    state.runId,
                    state.label,
                    datasetPath.toString(),
                    state.topK,
                    state.adminUserId,
                    RagEvalCaseRunner.EVAL_REQUESTER_ID,
                    generatorModels.isEmpty() ? "n/a" : String.join(",", generatorModels),
                    judgeModels.isEmpty() ? "n/a" : String.join(",", judgeModels),
                    state.startedAt,
                    finishedAt,
                    java.time.Duration.between(state.startedAt, finishedAt).toMillis()
            );
            EvalReport report = new EvalReport(runInfo, summarize(cases, results), results);
            Path reportDirectory = resolveOutputDirectory();
            Files.createDirectories(reportDirectory);
            Path reportPath = reportDirectory.resolve(state.runId + ".json");
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(reportPath.toFile(), report);
            state.complete(report, reportPath);
        } catch (Exception exception) {
            logger.error("RAG 评测运行失败: runId={}, error={}", state.runId, exception.getMessage(), exception);
            state.fail(exception.getMessage());
        } finally {
            synchronized (this) {
                if (state.runId.equals(activeRunId)) {
                    activeRunId = null;
                }
            }
        }
    }

    private EvalReport.Summary summarize(List<EvalCase> cases, List<EvalCaseResult> results) {
        int answerable = 0;
        int retrievalHits = 0;
        int goldTop1 = 0;
        double reciprocalRankSum = 0d;
        double evidenceRecallSum = 0d;
        double ndcgSum = 0d;
        int negativeEligible = 0;
        int negativeHits = 0;
        int generated = 0;
        int judged = 0;
        int correct = 0;
        int noAnswer = 0;
        int noAnswerCorrect = 0;
        double scoreSum = 0d;
        int scored = 0;
        double citationPrecisionSum = 0d;
        double citationCoverageSum = 0d;
        int citationCases = 0;
        Map<String, Long> diagnoses = emptyDiagnoses();
        Map<String, Long> modes = new LinkedHashMap<>();
        int rewriteAttemptedCases = 0;
        int rewriteFallbackCases = 0;
        int queryVariantCountSum = 0;
        long rewriteLatencySum = 0L;
        int rewritePromptTokens = 0;
        int rewriteCompletionTokens = 0;
        int rrfCases = 0;
        int rrfUnionCandidateSum = 0;
        long thresholdDiscardedCount = 0L;
        long failedChannelCount = 0L;
        long ignoredBelowFusionDepthCount = 0L;
        int rerankCases = 0;
        int rerankFallbackCases = 0;
        int rerankCandidateSum = 0;
        long rerankLatencySum = 0L;

        for (int index = 0; index < cases.size(); index++) {
            EvalCase evalCase = cases.get(index);
            EvalCaseResult result = results.get(index);
            if (evalCase.unanswerable()) {
                noAnswer++;
                if (Boolean.TRUE.equals(result.judgeCorrect())) {
                    noAnswerCorrect++;
                }
            } else {
                answerable++;
                if (Boolean.TRUE.equals(result.retrievalHit())) {
                    retrievalHits++;
                }
                if (Integer.valueOf(1).equals(result.goldRank())) {
                    goldTop1++;
                }
                if (result.goldRank() != null && result.goldRank() > 0) {
                    reciprocalRankSum += 1d / result.goldRank();
                }
                evidenceRecallSum += result.evidenceRecallAtK();
                ndcgSum += result.ndcgAtK();
                if (!evalCase.negativeSnippets().isEmpty()) {
                    negativeEligible++;
                    if (result.negativeRank() != null && result.negativeRank() > 0) {
                        negativeHits++;
                    }
                }
            }

            if (result.answer() != null) {
                generated++;
                citationCases++;
                citationPrecisionSum += result.citations().precision();
                citationCoverageSum += result.citations().coverage();
            }
            if (result.judgeCorrect() != null) {
                judged++;
                if (result.judgeCorrect()) {
                    correct++;
                }
            }
            if (result.judgeScore() != null) {
                scoreSum += result.judgeScore();
                scored++;
            }
            diagnoses.computeIfPresent(result.diagnosis(), (key, count) -> count + 1);
            String mode = result.retrievedItems().isEmpty()
                    ? "EMPTY"
                    : result.retrievedItems().get(0).retrievalMode();
            modes.merge(mode == null ? "UNKNOWN" : mode, 1L, Long::sum);
            if (result.queryPlan() != null) {
                queryVariantCountSum += result.queryPlan().variants().size();
                rewriteLatencySum += result.queryPlan().rewriteLatencyMs();
                rewritePromptTokens += result.queryPlan().promptTokens();
                rewriteCompletionTokens += result.queryPlan().completionTokens();
                if (result.queryPlan().rewriteAttempted()) {
                    rewriteAttemptedCases++;
                }
                if (result.queryPlan().fallback()) {
                    rewriteFallbackCases++;
                }
            }
            if (result.rrfStats() != null) {
                rrfCases++;
                rrfUnionCandidateSum += result.rrfStats().unionCandidateCount();
                thresholdDiscardedCount += result.rrfStats().thresholdDiscardedCount();
                failedChannelCount += result.rrfStats().failedChannelCount();
                ignoredBelowFusionDepthCount += result.rrfStats().ignoredBelowFusionDepthCount();
            }
            if (result.rerankTrace() != null && result.rerankTrace().enabled()) {
                rerankCases++;
                rerankCandidateSum += result.rerankTrace().candidateCount();
                rerankLatencySum += result.rerankTrace().latencyMs();
                if (result.rerankTrace().fallback()) {
                    rerankFallbackCases++;
                }
            }
        }

        Map<String, EvalReport.CategorySummary> categories = summarizeCategories(cases, results);
        EvalReport.QuerySummary querySummary = new EvalReport.QuerySummary(
                rewriteAttemptedCases,
                rewriteFallbackCases,
                cases.isEmpty() ? 0d : (double) queryVariantCountSum / cases.size(),
                cases.isEmpty() ? 0d : (double) rewriteLatencySum / cases.size(),
                rewritePromptTokens,
                rewriteCompletionTokens
        );
        EvalReport.RrfSummary rrfSummary = new EvalReport.RrfSummary(
                rrfCases,
                rrfCases == 0 ? 0d : (double) rrfUnionCandidateSum / rrfCases,
                thresholdDiscardedCount,
                failedChannelCount,
                ignoredBelowFusionDepthCount
        );
        EvalReport.RerankSummary rerankSummary = new EvalReport.RerankSummary(
                rerankCases,
                rerankFallbackCases,
                rerankCases == 0 ? 0d : (double) rerankCandidateSum / rerankCases,
                rerankCases == 0 ? 0d : (double) rerankLatencySum / rerankCases
        );
        return new EvalReport.Summary(
                cases.size(),
                answerable,
                noAnswer,
                retrievalHits,
                ratio(retrievalHits, answerable),
                goldTop1,
                ratio(goldTop1, answerable),
                ratio(reciprocalRankSum, answerable),
                ratio(evidenceRecallSum, answerable),
                ratio(ndcgSum, answerable),
                ratio(negativeHits, negativeEligible),
                generated,
                judged,
                correct,
                judged == 0 ? null : ratio(correct, judged),
                scored == 0 ? null : scoreSum / scored,
                noAnswer,
                noAnswerCorrect,
                noAnswer == 0 ? null : ratio(noAnswerCorrect, noAnswer),
                citationCases == 0 ? null : citationPrecisionSum / citationCases,
                citationCases == 0 ? null : citationCoverageSum / citationCases,
                diagnoses,
                modes,
                categories,
                querySummary,
                rrfSummary,
                rerankSummary
        );
    }

    private Map<String, EvalReport.CategorySummary> summarizeCategories(
            List<EvalCase> cases,
            List<EvalCaseResult> results
    ) {
        Map<String, List<Integer>> grouped = new LinkedHashMap<>();
        for (int index = 0; index < cases.size(); index++) {
            grouped.computeIfAbsent(cases.get(index).category(), ignored -> new ArrayList<>()).add(index);
        }
        Map<String, EvalReport.CategorySummary> summary = new LinkedHashMap<>();
        for (Map.Entry<String, List<Integer>> entry : grouped.entrySet()) {
            int answerable = 0;
            int correct = 0;
            int judged = 0;
            int hits = 0;
            int top1 = 0;
            int negativeEligible = 0;
            int negativeHits = 0;
            double rr = 0d;
            double evidenceRecall = 0d;
            double ndcg = 0d;
            double score = 0d;
            int scored = 0;
            Map<String, Long> diagnoses = emptyDiagnoses();
            for (Integer index : entry.getValue()) {
                EvalCase evalCase = cases.get(index);
                EvalCaseResult result = results.get(index);
                if (!evalCase.unanswerable()) {
                    answerable++;
                    if (Boolean.TRUE.equals(result.retrievalHit())) {
                        hits++;
                    }
                    if (Integer.valueOf(1).equals(result.goldRank())) {
                        top1++;
                    }
                    if (result.goldRank() != null && result.goldRank() > 0) {
                        rr += 1d / result.goldRank();
                    }
                    evidenceRecall += result.evidenceRecallAtK();
                    ndcg += result.ndcgAtK();
                    if (!evalCase.negativeSnippets().isEmpty()) {
                        negativeEligible++;
                        if (result.negativeRank() != null && result.negativeRank() > 0) {
                            negativeHits++;
                        }
                    }
                }
                if (result.judgeCorrect() != null) {
                    judged++;
                    if (result.judgeCorrect()) {
                        correct++;
                    }
                }
                if (result.judgeScore() != null) {
                    score += result.judgeScore();
                    scored++;
                }
                diagnoses.computeIfPresent(result.diagnosis(), (key, count) -> count + 1);
            }
            summary.put(entry.getKey(), new EvalReport.CategorySummary(
                    entry.getValue().size(),
                    answerable,
                    correct,
                    judged == 0 ? null : ratio(correct, judged),
                    scored == 0 ? null : score / scored,
                    ratio(hits, answerable),
                    ratio(rr, answerable),
                    ratio(evidenceRecall, answerable),
                    ratio(ndcg, answerable),
                    ratio(negativeHits, negativeEligible),
                    diagnoses
            ));
        }
        return summary;
    }

    private Map<String, Long> emptyDiagnoses() {
        Map<String, Long> diagnoses = new LinkedHashMap<>();
        for (EvalDiagnosis diagnosis : EvalDiagnosis.values()) {
            diagnoses.put(diagnosis.name(), 0L);
        }
        return diagnoses;
    }

    private Path resolveDatasetPath(Path projectRoot, String datasetPath) {
        String configured = datasetPath == null || datasetPath.isBlank()
                ? "eval/rag-baseline/hard_questions.jsonl"
                : datasetPath;
        Path candidate = Path.of(configured);
        Path resolved = candidate.isAbsolute()
                ? candidate.toAbsolutePath().normalize()
                : projectRoot.resolve(candidate).normalize();
        if (!resolved.startsWith(projectRoot)) {
            throw new IllegalArgumentException("datasetPath 必须位于项目目录内");
        }
        if (!Files.isRegularFile(resolved)) {
            throw new IllegalArgumentException("评测文件不存在: " + resolved);
        }
        return resolved;
    }

    private Path resolveOutputDirectory() {
        Path candidate = Path.of(outputDir);
        return candidate.isAbsolute()
                ? candidate.normalize()
                : Path.of(System.getProperty("user.dir")).resolve(candidate).normalize();
    }

    private RunState requireRun(String runId) {
        RunState state = runs.get(runId);
        if (state == null) {
            throw new IllegalArgumentException("评测任务不存在: " + runId);
        }
        return state;
    }

    private void trimRuns() {
        if (runs.size() <= MAX_RUNS_RETAINED) {
            return;
        }
        runs.entrySet().stream()
                .filter(entry -> !"RUNNING".equals(entry.getValue().status))
                .sorted(Comparator.comparing(entry -> entry.getValue().startedAt))
                .limit(runs.size() - MAX_RUNS_RETAINED)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(runs::remove);
    }

    private double ratio(double numerator, double denominator) {
        return denominator <= 0d ? 0d : numerator / denominator;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
    }

    public record EvalRunView(
            String runId,
            String label,
            String status,
            String datasetPath,
            int topK,
            int totalCases,
            int completedCases,
            LocalDateTime startedAt,
            LocalDateTime finishedAt,
            String error,
            String reportPath,
            EvalReport.Summary summary
    ) {
    }

    private static final class RunState {
        private final String runId;
        private final String label;
        private final String datasetPath;
        private final int topK;
        private final String adminUserId;
        private final int totalCases;
        private final LocalDateTime startedAt;
        private volatile String status = "QUEUED";
        private volatile int completedCases;
        private volatile LocalDateTime finishedAt;
        private volatile String error;
        private volatile Path reportPath;
        private volatile EvalReport report;
        private final List<EvalCaseResult> completedResults = new ArrayList<>();

        private RunState(String runId,
                         String label,
                         String datasetPath,
                         int topK,
                         String adminUserId,
                         int totalCases) {
            this.runId = runId;
            this.label = label;
            this.datasetPath = datasetPath;
            this.topK = topK;
            this.adminUserId = adminUserId;
            this.totalCases = totalCases;
            this.startedAt = LocalDateTime.now();
        }

        private void markRunning() {
            status = "RUNNING";
        }

        private synchronized void recordCompleted(EvalCaseResult result) {
            completedResults.add(result);
            completedCases = completedResults.size();
        }

        private synchronized void complete(EvalReport report, Path reportPath) {
            this.report = report;
            this.reportPath = reportPath;
            this.finishedAt = LocalDateTime.now();
            this.status = "COMPLETED";
        }

        private synchronized void fail(String error) {
            this.error = error;
            this.finishedAt = LocalDateTime.now();
            this.status = "FAILED";
        }

        private EvalRunView view() {
            return new EvalRunView(
                    runId,
                    label,
                    status,
                    datasetPath,
                    topK,
                    totalCases,
                    completedCases,
                    startedAt,
                    finishedAt,
                    error,
                    reportPath == null ? null : reportPath.toString(),
                    report == null ? null : report.summary()
            );
        }
    }
}
