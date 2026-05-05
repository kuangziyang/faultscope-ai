package com.example.exceptionagent.agent;

import com.example.exceptionagent.evidence.InMemoryEvidenceBoard;
import com.example.exceptionagent.agentscope.AgentScopeSupervisorRunner;
import com.example.exceptionagent.llm.LlmClient;
import com.example.exceptionagent.model.AnalysisTask;
import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.model.FinalDiagnosis;
import com.example.exceptionagent.model.HypothesisEvaluation;
import com.example.exceptionagent.model.ReasoningState;
import com.example.exceptionagent.model.ToolTask;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SupervisorAgentTest {
    @Test
    void planUsesModelResponseInsteadOfScenarioSpecificRules() {
        LlmClient llmClient = (systemPrompt, userPrompt) -> """
                {
                  "hypotheses": ["先判断是否存在资源泄露或事务边界问题"],
                  "tasks": [
                    {
                      "targetAgent": "LogAgent",
                      "objective": "查询输入相关日志",
                      "queries": ["traceId", "error", "stacktrace"],
                      "expectedSignals": ["log_signal"]
                    },
                    {
                      "targetAgent": "CodeAgent",
                      "objective": "查找堆栈对应代码路径",
                      "queries": ["OrderService", "resetDemoData"],
                      "expectedSignals": ["code_signal"]
                    }
                  ],
                  "reasoningNote": "继续补充证据后再下结论"
                }
                """;
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);
        AnalysisTask task = AnalysisTask.created("generic java exception");
        AgentContext context = new AgentContext(task, "generic java exception", new InMemoryEvidenceBoard());

        ReasoningState plan = supervisorAgent.plan(context);

        assertThat(plan.hypotheses()).contains("先判断是否存在资源泄露或事务边界问题");
        assertThat(plan.nextTasks()).hasSize(2);
        assertThat(plan.nextTasks().get(0).targetAgent()).isEqualTo("LogAgent");
        assertThat(plan.nextTasks().get(1).targetAgent()).isEqualTo("CodeAgent");
    }

    @Test
    void planPromptIncludesUserInputAndEvidenceSummary() {
        class CapturingLlmClient implements LlmClient {
            private String capturedUserPrompt = "";

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                capturedUserPrompt = userPrompt;
                return """
                        {
                          "hypotheses": ["H1: Druid abandon connection 需要检查代码资源释放"],
                      "tasks": [
                        {
                          "targetAgent": "CodeAgent",
                          "objective": "检查 resetDemoData 连接关闭逻辑",
                          "queries": ["OrderService.resetDemoData", "Connection close"],
                          "expectedSignals": ["missing_close"],
                          "hypothesisIds": ["H1"]
                        }
                      ],
                      "reasoningNote": "基于输入堆栈规划"
                        }
                        """;
            }
        }
        CapturingLlmClient llmClient = new CapturingLlmClient();
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        AnalysisTask task = AnalysisTask.created("""
                com.alibaba.druid.pool.DruidDataSource : abandon connection
                at com.example.order.OrderService.resetDemoData(OrderService.java:32)
                """);
        board.append(EvidenceItem.create(task.id(), "InputAgent", "user-input", "text",
                "输入包含 Druid abandon connection", "OrderService.resetDemoData", List.of("druid"), 0.9));

        supervisorAgent.plan(new AgentContext(task, task.input(), board));

        assertThat(llmClient.capturedUserPrompt)
                .contains("abandon connection")
                .contains("OrderService.resetDemoData")
                .contains("EvidenceBoard");
    }

    @Test
    void routeKnowledgeBuildsPrePlanKnowledgeAgentTask() {
        class CapturingLlmClient implements LlmClient {
            private String capturedSystemPrompt = "";
            private String capturedUserPrompt = "";

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                capturedSystemPrompt = systemPrompt;
                capturedUserPrompt = userPrompt;
                return """
                        {
                          "hypotheses": [],
                          "tasks": [
                            {
                              "targetAgent": "KnowledgeAgent",
                              "taskKind": "QUERY",
                              "objective": "围绕 Druid abandon connection 检索常见原因和排查经验",
                              "queries": ["DruidDataSource abandon connection", "JDBC Connection close"],
                              "expectedSignals": ["knowledge_card_hit", "common_hypotheses"],
                              "hypothesisIds": [],
                              "evidenceGaps": ["生成假设前需要补充常见原因和判定标准"],
                              "acceptanceCriteria": ["返回候选假设、证据缺口、取证路径和反模式，不给最终根因"]
                            }
                          ],
                          "reasoningNote": "正式生成假设前先查 LLM Wiki 经验"
                        }
                        """;
            }
        }
        CapturingLlmClient llmClient = new CapturingLlmClient();
        SupervisorAgent supervisorAgent = new SupervisorAgent(new AgentScopeSupervisorRunner(llmClient));
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        AnalysisTask task = AnalysisTask.created("DruidDataSource abandon connection");
        board.append(EvidenceItem.create(task.id(), "InputAgent", "input", "text",
                "识别异常类型为 connection_pool_abandoned", "service=faultscope-demo-service",
                List.of("connection_pool_abandoned"), 0.9));

        ReasoningState route = supervisorAgent.routeKnowledge(new AgentContext(task, task.input(), board));

        assertThat(llmClient.capturedSystemPrompt)
                .contains("知识路由阶段")
                .contains("targetAgent 只能是 KnowledgeAgent");
        assertThat(llmClient.capturedUserPrompt)
                .contains("DruidDataSource abandon connection")
                .contains("EvidenceBoard");
        assertThat(route.hypotheses()).isEmpty();
        assertThat(route.nextTasks()).singleElement().satisfies(taskItem -> {
            assertThat(taskItem.targetAgent()).isEqualTo("KnowledgeAgent");
            assertThat(taskItem.hypothesisIds()).isEmpty();
            assertThat(taskItem.objective()).contains("常见原因").contains("排查经验");
        });
    }

    @Test
    void planFiltersKnowledgeAgentFromFormalEvidenceTasks() {
        LlmClient llmClient = (systemPrompt, userPrompt) -> """
                {
                  "hypotheses": ["H1: 代码层存在连接未关闭"],
                  "tasks": [
                    {
                      "targetAgent": "KnowledgeAgent",
                      "objective": "继续查知识库",
                      "queries": ["abandon connection"],
                      "expectedSignals": ["knowledge_reference"],
                      "hypothesisIds": ["H1"]
                    },
                    {
                      "targetAgent": "CodeAgent",
                      "objective": "检查 resetDemoData 是否关闭 Connection",
                      "queries": ["OrderService.resetDemoData", "Connection.close"],
                      "expectedSignals": ["missing_close"],
                      "hypothesisIds": ["H1"]
                    }
                  ],
                  "reasoningNote": "正式论证只保留事实取证 Agent"
                }
                """;
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);

        ReasoningState plan = supervisorAgent.plan(new AgentContext(
                AnalysisTask.created("DruidDataSource abandon connection"),
                "DruidDataSource abandon connection",
                new InMemoryEvidenceBoard()
        ));

        assertThat(plan.nextTasks()).extracting(ToolTask::targetAgent)
                .containsExactly("CodeAgent");
        assertThat(plan.reasoningNote()).contains("过滤模型返回的未知 Agent");
    }

    @Test
    void planKeepsTaskHypothesisIdsForEvidenceBoardDisplay() {
        LlmClient llmClient = (systemPrompt, userPrompt) -> """
                {
                  "hypotheses": [
                    "H1: 代码层存在连接未关闭",
                    "H2: 数据库锁等待导致连接持有过久"
                  ],
                  "tasks": [
                    {
                      "targetAgent": "CodeAgent",
                      "objective": "检查 resetDemoData 是否关闭 Connection",
                      "queries": ["OrderService.resetDemoData", "Connection.close"],
                      "expectedSignals": ["missing_close"],
                      "hypothesisIds": ["H1"]
                    },
                    {
                      "targetAgent": "DatabaseAgent",
                      "objective": "检查是否存在锁等待",
                      "queries": ["show processlist"],
                      "expectedSignals": ["lock_wait"],
                      "hypothesisIds": ["H2"]
                    }
                  ],
                  "reasoningNote": "按假设分派取证"
                }
                """;
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);

        ReasoningState plan = supervisorAgent.plan(new AgentContext(
                AnalysisTask.created("abandon connection"),
                "abandon connection",
                new InMemoryEvidenceBoard()
        ));

        assertThat(plan.nextTasks().get(0).hypothesisIds()).containsExactly("H1");
        assertThat(plan.nextTasks().get(1).hypothesisIds()).containsExactly("H2");
    }

    @Test
    void planParsesTaskKindEvidenceGapsAndAcceptanceCriteria() {
        LlmClient llmClient = (systemPrompt, userPrompt) -> """
                {
                  "hypotheses": ["H1: 某候选原因需要通过事实和统计闭合证据缺口"],
                  "tasks": [
                    {
                      "targetAgent": "LogAgent",
                      "taskKind": "QUERY",
                      "objective": "查询与当前假设相关的原始日志事实",
                      "queries": ["具体观测锚点"],
                      "expectedSignals": ["raw_log_fact"],
                      "hypothesisIds": ["H1"],
                      "evidenceGaps": ["缺少原始日志事实"],
                      "acceptanceCriteria": ["返回具体日志片段且包含时间、组件和观测锚点"]
                    },
                    {
                      "targetAgent": "DatabaseAgent",
                      "taskKind": "STATISTICS",
                      "objective": "统计当前假设相关的资源状态是否超过阈值",
                      "queries": ["只读统计命令"],
                      "expectedSignals": ["threshold_exceeded"],
                      "hypothesisIds": ["H1"],
                      "evidenceGaps": ["缺少是否超过阈值的统计结论"],
                      "acceptanceCriteria": ["返回可比较的数值、阈值和结论"]
                    }
                  ],
                  "reasoningNote": "按证据缺口分解查询和统计任务"
                }
                """;
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);

        ReasoningState plan = supervisorAgent.plan(new AgentContext(
                AnalysisTask.created("generic issue"),
                "generic issue",
                new InMemoryEvidenceBoard()
        ));

        assertThat(plan.nextTasks()).hasSize(2);
        assertThat(plan.nextTasks().get(0).taskKind()).isEqualTo("QUERY");
        assertThat(plan.nextTasks().get(0).evidenceGaps()).containsExactly("缺少原始日志事实");
        assertThat(plan.nextTasks().get(0).acceptanceCriteria()).containsExactly("返回具体日志片段且包含时间、组件和观测锚点");
        assertThat(plan.nextTasks().get(1).taskKind()).isEqualTo("STATISTICS");
        assertThat(plan.nextTasks().get(1).evidenceGaps()).containsExactly("缺少是否超过阈值的统计结论");
    }

    @Test
    void planFiltersUnsupportedAgentsBeforeScheduling() {
        LlmClient weakLlm = (systemPrompt, userPrompt) -> """
                {
                  "hypotheses": [
                    "JVM频繁Full GC导致STW停顿引发请求超时",
                    "数据库连接池耗尽导致线程阻塞",
                    "下游第三方接口响应延迟引发级联超时"
                  ],
                  "tasks": [
                    {
                      "targetAgent": "MetricAgent",
                      "objective": "拉取CPU使用率、堆内存趋势、活跃线程数及接口RT指标",
                      "queries": ["jvm.cpu.load", "jvm.heap.usage.percent"],
                      "expectedSignals": ["cpu_spike"]
                    }
                  ],
                  "reasoningNote": "当前未提供具体故障现象与时间窗口"
                }
                """;
        SupervisorAgent supervisorAgent = new SupervisorAgent(weakLlm);
        AnalysisTask task = AnalysisTask.created("generic java exception");

        ReasoningState plan = supervisorAgent.plan(new AgentContext(task, task.input(), new InMemoryEvidenceBoard()));

        assertThat(plan.nextTasks()).isEmpty();
        assertThat(plan.hypotheses()).contains("JVM频繁Full GC导致STW停顿引发请求超时");
        assertThat(plan.reasoningNote())
                .contains("当前未提供具体故障现象与时间窗口")
                .contains("过滤模型返回的未知 Agent");
    }

    @Test
    void evaluateDowngradesSupportedWhenEvidenceOnlyShowsSymptom() {
        LlmClient llmClient = (systemPrompt, userPrompt) -> """
                {
                  "hypothesisId": "H1",
                  "status": "SUPPORTED",
                  "confidence": 0.9,
                  "stopReasoning": true,
                  "nextTasks": [],
                  "reasoningNote": "查到相关异常日志，判断假设成立"
                }
                """;
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        AnalysisTask task = AnalysisTask.created("java exception");
        board.append(new EvidenceItem(
                "e1", task.id(), "LogAgent", "LokiQueryTool", "LOG",
                "NEUTRAL", List.of("缺少根因证据"), List.of("需要证明为什么触发"),
                "查询相关错误日志", "查到 abandon connection 日志", "ERROR abandon connection",
                List.of("symptom_log_found"), List.of("H1"),
                0.82, Instant.now()
        ));

        HypothesisEvaluation evaluation = supervisorAgent.evaluate(
                new AgentContext(task, task.input(), board),
                "H1",
                "H1: 某个具体原因导致错误发生",
                List.of()
        );

        assertThat(evaluation.status()).isEqualTo("INSUFFICIENT");
        assertThat(evaluation.confidence()).isLessThanOrEqualTo(0.45);
        assertThat(evaluation.reasoningNote()).contains("没有 stance=SUPPORTS");
    }

    @Test
    void planFiltersUnsupportedToolAgentsReturnedByModel() {
        LlmClient llmClient = (systemPrompt, userPrompt) -> """
                {
                  "hypotheses": ["H1: 配置文件存在不合理参数"],
                  "tasks": [
                    {
                      "targetAgent": "ConfigAgent",
                      "taskKind": "QUERY",
                      "objective": "检查配置文件",
                      "queries": ["application.properties"],
                      "expectedSignals": ["config_value"],
                      "hypothesisIds": ["H1"],
                      "evidenceGaps": ["缺少配置参数事实"],
                      "acceptanceCriteria": ["返回具体配置项和值"]
                    },
                    {
                      "targetAgent": "CodeAgent",
                      "taskKind": "QUERY",
                      "objective": "通过代码仓库读取配置文件",
                      "queries": ["application.properties"],
                      "expectedSignals": ["config_value"],
                      "hypothesisIds": ["H1"],
                      "evidenceGaps": ["缺少配置参数事实"],
                      "acceptanceCriteria": ["返回具体配置项和值"]
                    }
                  ],
                  "reasoningNote": "检查配置"
                }
                """;
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);

        ReasoningState plan = supervisorAgent.plan(new AgentContext(
                AnalysisTask.created("configuration issue"),
                "configuration issue",
                new InMemoryEvidenceBoard()
        ));

        assertThat(plan.nextTasks()).extracting(ToolTask::targetAgent)
                .containsExactly("CodeAgent");
        assertThat(plan.reasoningNote()).contains("过滤模型返回的未知 Agent");
    }


    @Test
    void runFallsBackToModelPlanWhenNoScenarioSpecificRuleMatches() {
        LlmClient llmClient = new LlmClient() {
            @Override
            public String complete(String systemPrompt, String userPrompt) {
                if (userPrompt.contains("已形成的假设")) {
                    return """
                            {
                              "hypotheses": ["先观察日志与代码，再决定是否追问用户"],
                              "tasks": [
                                {
                                  "targetAgent": "LogAgent",
                                  "objective": "查日志",
                                  "queries": ["traceId"],
                                  "expectedSignals": ["log_signal"]
                                }
                              ],
                              "reasoningNote": "先取日志证据"
                            }
                            """;
                }
                return """
                        {
                          "hypotheses": ["先观察日志与代码"],
                          "tasks": [
                            {
                              "targetAgent": "LogAgent",
                              "objective": "查日志",
                              "queries": ["traceId"],
                              "expectedSignals": ["log_signal"]
                            }
                          ],
                          "reasoningNote": "先取日志证据"
                        }
                        """;
            }
        };
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);
        AgentContext context = new AgentContext(AnalysisTask.created("generic exception"), "generic exception", new InMemoryEvidenceBoard());

        AgentOutput output = supervisorAgent.run(context);

        assertThat(output.summary()).contains("总控推理");
        assertThat(output.recommendedAgents()).contains("LogAgent");
    }

    @Test
    void runKeepsFullSupervisorReasoningForFrontendDisplay() {
        String longReasoning = """
                {
                  "hypotheses": [
                    "H1: 这是一个非常长的主控推理内容，用于验证前端主控分析过程不能被后端截断。",
                    "H2: 当模型返回完整 JSON 时，页面应该通过滚动查看完整内容，而不是只看到省略号。",
                    "H3: 这个测试会让 summary 长度超过旧实现的 220 字限制，确保完整内容被保留下来。"
                  ],
                  "tasks": [
                    {
                      "targetAgent": "CodeAgent",
                      "objective": "检索堆栈中出现的方法，确认是否存在资源未关闭、事务未提交或异常路径遗漏清理逻辑。",
                      "queries": ["OrderService", "resetDemoData", "DruidDataSource", "getConnection"],
                      "expectedSignals": ["connection_leak", "missing_close", "real_code_shell"]
                    }
                  ],
                  "reasoningNote": "这里是最后一段长文本，旧代码会在中间插入省略号；新代码必须完整返回到前端。"
                }
                """;
        LlmClient llmClient = (systemPrompt, userPrompt) -> longReasoning;
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);

        AgentOutput output = supervisorAgent.run(new AgentContext(
                AnalysisTask.created("generic exception"),
                "generic exception",
                new InMemoryEvidenceBoard()
        ));

        assertThat(output.summary()).contains("这里是最后一段长文本");
        assertThat(output.summary()).doesNotContain("...");
    }

    @Test
    void diagnoseUsesModelJsonInsteadOfSignalRules() {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        AnalysisTask task = AnalysisTask.created("connection leak");
        board.append(EvidenceItem.create(task.id(), "CodeAgent", "agentscope-shell-tool", "code",
                "真实代码检索命中资源泄露", "OrderService.java#resetDemoData",
                List.of("real_code_shell", "connection_not_closed"), 0.9));
        LlmClient llmClient = (systemPrompt, userPrompt) -> """
                {
                  "rootCause": "模型判断：resetDemoData 中连接生命周期管理缺失",
                  "confidence": 0.87,
                  "repairSuggestions": ["改为 try-with-resources", "补充提交回滚日志"],
                  "reasoningNote": "基于 EvidenceBoard 中的代码证据归因"
                }
                """;
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);

        FinalDiagnosis diagnosis = supervisorAgent.diagnose(new AgentContext(task, task.input(), board));

        assertThat(diagnosis.rootCause()).isEqualTo("模型判断：resetDemoData 中连接生命周期管理缺失");
        assertThat(diagnosis.confidence()).isEqualTo(0.87);
        assertThat(diagnosis.repairSuggestions()).containsExactly("改为 try-with-resources", "补充提交回滚日志");
        assertThat(diagnosis.reasoningNote()).isEqualTo("基于 EvidenceBoard 中的代码证据归因");
    }

    @Test
    void diagnoseAcceptsSnakeCaseModelJson() {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        AnalysisTask task = AnalysisTask.created("connection leak");
        board.append(EvidenceItem.create(task.id(), "CodeAgent", "agentscope-shell-tool", "code",
                "真实代码检索命中资源泄露", "OrderService.java#resetDemoData",
                List.of("real_code_shell", "connection_not_closed"), 0.9));
        LlmClient llmClient = (systemPrompt, userPrompt) -> """
                {
                  "root_cause": "OrderService.resetDemoData 方法中存在数据库连接未正确关闭的情况",
                  "confidence": 0.86,
                  "fix_direction": "在 resetDemoData 方法中使用 try-with-resources 或 finally 关闭连接",
                  "reasoning_note": "H2 已被 CodeAgent 的代码证据支持"
                }
                """;
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);

        FinalDiagnosis diagnosis = supervisorAgent.diagnose(new AgentContext(task, task.input(), board));

        assertThat(diagnosis.rootCause()).contains("resetDemoData").contains("未正确关闭");
        assertThat(diagnosis.confidence()).isEqualTo(0.86);
        assertThat(diagnosis.repairSuggestions())
                .containsExactly("在 resetDemoData 方法中使用 try-with-resources 或 finally 关闭连接");
        assertThat(diagnosis.reasoningNote()).isEqualTo("H2 已被 CodeAgent 的代码证据支持");
    }

    @Test
    void evaluationPromptRequiresConcreteKeyEvidenceBeforeSupportingHypothesis() {
        class CapturingLlmClient implements LlmClient {
            private String capturedUserPrompt = "";

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                capturedUserPrompt = userPrompt;
                return """
                        {
                          "hypothesisId": "H1",
                          "status": "INSUFFICIENT",
                          "confidence": 0.35,
                          "stopReasoning": false,
                          "nextTasks": [],
                          "reasoningNote": "关键证据未命中，不能草率支持。"
                        }
                        """;
            }
        }
        CapturingLlmClient llmClient = new CapturingLlmClient();
        SupervisorAgent supervisorAgent = new SupervisorAgent(llmClient);
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        AnalysisTask task = AnalysisTask.created("Druid abandon connection");
        board.append(EvidenceItem.create(task.id(), "LogAgent", "loki", "log",
                "命中 Druid abandon connection 日志", "没有具体代码行证据", List.of("druid_abandoned_connection"), 0.8));
        board.append(EvidenceItem.create(task.id(), "CodeAgent", "shell", "code",
                "代码检索未命中", "code_no_hit", List.of("code_no_hit"), 0.3).withHypothesisIds(List.of("H1")));

        HypothesisEvaluation evaluation = supervisorAgent.evaluateHypothesis(
                new AgentContext(task, task.input(), board),
                "H1",
                "H1: Druid 数据源连接被放弃，可能是应用未关闭连接或数据库连接超时",
                List.of(ToolTask.of("CodeAgent", "检查 OrderService.resetDemoData 是否关闭 Connection",
                        List.of("OrderService.resetDemoData", "Connection.close"),
                        List.of("missing_close"), List.of("H1")))
        );

        assertThat(evaluation.status()).isEqualTo("INSUFFICIENT");
        assertThat(llmClient.capturedUserPrompt)
                .contains("关键证据")
                .contains("未命中、失败、无结果、泛化摘要")
                .contains("不能把该 H 标为 SUPPORTED")
                .contains("当前假设已执行取证任务");
    }
}
