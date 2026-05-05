package com.example.exceptionagent.core;

import com.example.exceptionagent.model.AnalysisMessage;
import com.example.exceptionagent.model.AnalysisReport;
import com.example.exceptionagent.model.AnalysisSession;
import com.example.exceptionagent.model.AnalysisTask;
import com.example.exceptionagent.model.EvidenceItem;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

@Service
public class AnalysisConversationService {
    private final JdbcTemplate jdbcTemplate;
    private final AnalysisService analysisService;
    private final Executor analysisExecutor;
    private final Map<String, AnalysisResult> snapshots = new ConcurrentHashMap<>();

    @Autowired
    public AnalysisConversationService(JdbcTemplate jdbcTemplate, AnalysisService analysisService) {
        this(jdbcTemplate, analysisService, Executors.newFixedThreadPool(4));
    }

    public AnalysisConversationService(JdbcTemplate jdbcTemplate, AnalysisService analysisService, Executor analysisExecutor) {
        this.jdbcTemplate = jdbcTemplate;
        this.analysisService = analysisService;
        this.analysisExecutor = analysisExecutor;
    }

    public ConversationResult start(String input) {
        String sessionId = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                        insert into analysis_session(id, title, status, created_at, updated_at)
                        values (?, ?, ?, ?, ?)
                        """,
                sessionId, title(input), "RUNNING", Timestamp.from(Instant.now()), Timestamp.from(Instant.now()));
        appendMessage(sessionId, "USER", input);
        initializeSnapshot(sessionId, input);
        submitAnalysis(sessionId);
        return get(sessionId);
    }

    public ConversationResult continueWith(String sessionId, String input) {
        appendMessage(sessionId, "USER", input);
        jdbcTemplate.update("update analysis_session set status = ?, updated_at = ? where id = ?",
                "RUNNING", Timestamp.from(Instant.now()), sessionId);
        initializeSnapshot(sessionId, combinedUserInput(sessionId));
        submitAnalysis(sessionId);
        return get(sessionId);
    }

    public ConversationResult get(String sessionId) {
        AnalysisSession session = loadSession(sessionId);
        AnalysisResult latest = snapshots.get(sessionId);
        UserInputRequest userInputRequest = latest == null ? new UserInputRequest(false, "") : userInputRequest(latest);
        boolean needsUserInput = session.status().equals("NEED_USER_INPUT");
        return new ConversationResult(session, listMessages(sessionId), latest, needsUserInput,
                needsUserInput ? userInputRequest.question() : "");
    }

    private void submitAnalysis(String sessionId) {
        analysisExecutor.execute(() -> {
            try {
                String combinedInput = combinedUserInput(sessionId);
                AnalysisResult result = analysisService.analyze(combinedInput, sessionId,
                        progress -> updateSnapshot(sessionId, progress, "RUNNING"));
                finishAnalysis(sessionId, result);
            } catch (RuntimeException e) {
                AnalysisResult failed = failedSnapshot(sessionId, e);
                snapshots.put(sessionId, failed);
                appendMessage(sessionId, "ASSISTANT", "分析失败：" + e.getMessage());
                jdbcTemplate.update("update analysis_session set status = ?, updated_at = ? where id = ?",
                        "FAILED", Timestamp.from(Instant.now()), sessionId);
            }
        });
    }

    private void finishAnalysis(String sessionId, AnalysisResult result) {
        UserInputRequest userInputRequest = userInputRequest(result);
        AnalysisResult visibleResult = result;
        String status = "COMPLETED";
        String assistantMessage = result.report().rootCause();
        if (userInputRequest.needsUserInput()) {
            status = "NEED_USER_INPUT";
            visibleResult = new AnalysisResult(
                    result.task().withStatus(TaskStatus.NEED_USER_INPUT),
                    result.report(),
                    result.evidence(),
                    result.agentRuns(),
                    result.debugTraces()
            );
            assistantMessage = userInputRequest.question();
        }
        snapshots.put(sessionId, visibleResult);
        appendMessage(sessionId, "ASSISTANT", assistantMessage);
        jdbcTemplate.update("update analysis_session set status = ?, updated_at = ? where id = ?",
                status, Timestamp.from(Instant.now()), sessionId);
    }

    private void updateSnapshot(String sessionId, AnalysisResult result, String status) {
        snapshots.put(sessionId, result);
        jdbcTemplate.update("update analysis_session set status = ?, updated_at = ? where id = ?",
                status, Timestamp.from(Instant.now()), sessionId);
    }

    private void initializeSnapshot(String sessionId, String input) {
        AnalysisTask task = AnalysisTask.created(input);
        snapshots.put(sessionId, new AnalysisResult(
                task,
                new AnalysisReport("等待后台分析开始", 0.0, List.of(), List.of(), ""),
                List.of(),
                List.of()
        ));
    }

    private AnalysisResult failedSnapshot(String sessionId, RuntimeException e) {
        AnalysisResult latest = snapshots.get(sessionId);
        AnalysisTask task = latest == null ? AnalysisTask.created("").withStatus(TaskStatus.FAILED)
                : latest.task().withStatus(TaskStatus.FAILED);
        return new AnalysisResult(
                task,
                new AnalysisReport("分析失败：" + e.getMessage(), 0.0, List.of(), List.of("查看后端运行日志定位失败原因"), ""),
                latest == null ? List.of() : latest.evidence(),
                latest == null ? List.of() : latest.agentRuns(),
                latest == null ? List.of() : latest.debugTraces()
        );
    }

    private void appendMessage(String sessionId, String role, String content) {
        jdbcTemplate.update("""
                        insert into analysis_message(id, session_id, role, content, created_at)
                        values (?, ?, ?, ?, ?)
                        """,
                UUID.randomUUID().toString(), sessionId, role, content, Timestamp.from(Instant.now()));
    }

    private AnalysisSession loadSession(String sessionId) {
        return jdbcTemplate.queryForObject("""
                        select id, title, status, created_at, updated_at
                        from analysis_session
                        where id = ?
                        """,
                (rs, rowNum) -> new AnalysisSession(
                        rs.getString("id"),
                        rs.getString("title"),
                        rs.getString("status"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()
                ),
                sessionId);
    }

    private List<AnalysisMessage> listMessages(String sessionId) {
        return jdbcTemplate.query("""
                        select id, session_id, role, content, created_at
                        from analysis_message
                        where session_id = ?
                        order by created_at, id
                        """,
                (rs, rowNum) -> new AnalysisMessage(
                        rs.getString("id"),
                        rs.getString("session_id"),
                        rs.getString("role"),
                        rs.getString("content"),
                        rs.getTimestamp("created_at").toInstant()
                ),
                sessionId);
    }

    private String combinedUserInput(String sessionId) {
        List<String> userMessages = jdbcTemplate.query("""
                        select content
                        from analysis_message
                        where session_id = ? and role = 'USER'
                        order by created_at, id
                        """,
                (rs, rowNum) -> rs.getString("content"),
                sessionId);
        return String.join("\n\n用户补充信息：\n", userMessages);
    }

    private UserInputRequest userInputRequest(AnalysisResult result) {
        boolean codeMissing = result.evidence().stream()
                .map(EvidenceItem::signals)
                .flatMap(List::stream)
                .anyMatch(signal -> signal.equals("code_path_missing") || signal.equals("code_not_configured"));
        if (codeMissing) {
            return new UserInputRequest(true, "我需要真实代码入口才能继续验证堆栈路径。请在 Agent 配置页为 CodeAgent 配置本地代码根目录，或在对话里提供 Git 仓库 URL、分支/tag/commit。");
        }
        if (hasSupportedRootCause(result)) {
            return new UserInputRequest(false, "");
        }
        if (result.report().confidence() < 0.55) {
            return new UserInputRequest(true, "当前证据不足以确认根因。请补充 traceId、服务名、发生时间窗口，或相关代码仓库/日志查询配置。");
        }
        return new UserInputRequest(false, "");
    }

    private boolean hasSupportedRootCause(AnalysisResult result) {
        boolean supportedHypothesis = result.agentRuns().stream()
                .filter(run -> "SupervisorAgent".equals(run.agentName()))
                .anyMatch(run -> run.summary().contains("论证结果：SUPPORTED")
                        || "SUPPORTED".equalsIgnoreCase(run.status()));
        if (supportedHypothesis) {
            return true;
        }
        return result.evidence().stream()
                .anyMatch(item -> "SUPPORTS".equalsIgnoreCase(item.stance()) && item.confidence() >= 0.65);
    }

    private String title(String input) {
        String normalized = input.replace('\n', ' ').replace('\r', ' ').trim();
        if (normalized.isBlank()) {
            return "异常分析会话";
        }
        return normalized.length() > 60 ? normalized.substring(0, 60) : normalized;
    }

    private record UserInputRequest(boolean needsUserInput, String question) {
    }
}
