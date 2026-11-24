package cn.edu.sit.ragbackend.controller;

import cn.edu.sit.ragbackend.service.eval.EvalReport;
import cn.edu.sit.ragbackend.service.eval.HumanReviewService;
import cn.edu.sit.ragbackend.service.eval.RagEvalService;
import cn.edu.sit.ragbackend.utils.JwtUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/eval")
public class RagEvalAdminController {

    private final RagEvalService evalService;
    private final HumanReviewService humanReviewService;
    private final JwtUtils jwtUtils;

    public RagEvalAdminController(RagEvalService evalService,
                                  HumanReviewService humanReviewService,
                                  JwtUtils jwtUtils) {
        this.evalService = evalService;
        this.humanReviewService = humanReviewService;
        this.jwtUtils = jwtUtils;
    }

    @PostMapping("/run")
    public ResponseEntity<?> startRun(@RequestHeader("Authorization") String token,
                                      @RequestBody EvalRunRequest request) {
        String jwt = token.startsWith("Bearer ") ? token.substring(7) : token;
        String adminUserId = jwtUtils.extractUserIdFromToken(jwt);
        if (adminUserId == null || adminUserId.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("code", 401, "message", "Invalid token"));
        }
        try {
            RagEvalService.EvalRunView view = evalService.start(
                    request.datasetPath(), request.topK(), request.label(), adminUserId
            );
            return ResponseEntity.ok(Map.of(
                    "code", 200,
                    "message", "评测任务已提交",
                    "data", view
            ));
        } catch (IllegalStateException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("code", 409, "message", exception.getMessage()));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest()
                    .body(Map.of("code", 400, "message", exception.getMessage()));
        }
    }

    @GetMapping("/runs")
    public ResponseEntity<?> listRuns() {
        List<RagEvalService.EvalRunView> runs = evalService.listRuns();
        return ResponseEntity.ok(Map.of(
                "code", 200,
                "message", "获取评测任务列表成功",
                "data", runs
        ));
    }

    @GetMapping("/runs/{runId}")
    public ResponseEntity<?> getRun(@PathVariable String runId) {
        try {
            return ResponseEntity.ok(Map.of(
                    "code", 200,
                    "message", "获取评测任务成功",
                    "data", evalService.getRun(runId)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("code", 404, "message", exception.getMessage()));
        }
    }

    @GetMapping("/runs/{runId}/report")
    public ResponseEntity<?> getReport(@PathVariable String runId) {
        try {
            EvalReport report = evalService.getReport(runId);
            return ResponseEntity.ok(Map.of(
                    "code", 200,
                    "message", "获取评测报告成功",
                    "data", report
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("code", 404, "message", exception.getMessage()));
        } catch (IllegalStateException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("code", 409, "message", exception.getMessage()));
        }
    }

    @PostMapping("/runs/{runId}/human-reviews")
    public ResponseEntity<?> submitHumanReviews(
            @PathVariable String runId,
            @RequestBody HumanReviewBatchRequest request) {
        try {
            HumanReviewService.HumanReviewSummary summary =
                    humanReviewService.submit(runId, request.reviews());
            return ResponseEntity.ok(Map.of(
                    "code", 200,
                    "message", "人工复核保存成功",
                    "data", summary
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest()
                    .body(Map.of("code", 400, "message", exception.getMessage()));
        } catch (IllegalStateException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("code", 409, "message", exception.getMessage()));
        }
    }

    @GetMapping("/runs/{runId}/human-reviews")
    public ResponseEntity<?> getHumanReviews(@PathVariable String runId) {
        try {
            return ResponseEntity.ok(Map.of(
                    "code", 200,
                    "message", "获取人工复核成功",
                    "data", humanReviewService.get(runId)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("code", 404, "message", exception.getMessage()));
        } catch (IllegalStateException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("code", 409, "message", exception.getMessage()));
        }
    }

    public record EvalRunRequest(String datasetPath, Integer topK, String label) {
    }

    public record HumanReviewBatchRequest(List<HumanReviewService.HumanReviewRequest> reviews) {
    }
}
