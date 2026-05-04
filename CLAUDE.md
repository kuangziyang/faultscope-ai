# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## 项目概述

FaultScope AI 是一个面向 Java 生产故障的智能根因分析平台。采用 **Supervisor + ToolAgent + EvidenceBoard** 架构，通过假设驱动 + 迭代取证的方式定位根因。

## 模块结构

```
faultscope-ai/
├── faultscope-server/           # Spring Boot 后端（Maven 项目）
├── faultscope-web/              # React/Vite 前端（npm 项目）
├── faultscope-demo-service/     # MySQL 锁超时演示服务（Maven 项目）
└── faultscope-architecture.drawio  # 架构设计图
```

## 核心架构（重构后）

### 设计原则

1. **假设驱动**：先提出假设 H1/H2/H3，再通过取证验证，而非直接猜测根因
2. **证据归因**：每条证据归属到具体假设，支持追溯和解释
3. **迭代收敛**：通过多轮取证 + 阶段性评估实现自动收敛
4. **知识图谱路由**：根据信号类型匹配假设模板，支持 fallback 降级

### 组件职责

| 组件 | 职责 | 关键接口 |
|------|------|---------|
| **SupervisorAgent** | 总控推理引擎，持有全局视图，负责假设生成、评估判断、因果推理 | `plan()`, `evaluateHypothesis()`, `diagnose()` |
| **Planner** | SupervisorAgent 内嵌工具，根据信号生成假设+取证计划 | `generate(signal)` |
| **Evaluator** | SupervisorAgent 内嵌工具，对证据做结构化评分 | `evaluate(hypothesis, evidence)` |
| **KnowledgeGraph** | 知识图谱存储，提供假设模板匹配、Fallback 分层 | `query(signals) → HypothesisSet` |
| **EvidenceBoard** | 证据存储，按任务ID组织，支持摘要生成 | `append()`, `list()`, `summary()` |
| **ToolAgents** | 工具型 Agent，负责执行具体取证（LogAgent, CodeAgent, DatabaseAgent 等）| `run(context)` |

### Fallback 分层机制

当知识图谱无法精确匹配时，按以下层级降级：

- **Layer 1**: 精确命中 → 直接使用知识图谱中的假设+评估标准
- **Layer 2**: 父类匹配 → 继承父类评估标准
- **Layer 3**: 领域关键词 → 使用通用假设池 + 自适应评估
- **Layer 4**: 完全陌生 → 纯 LLM 探索推理

## 关键文件说明

### 后端核心文件

| 文件 | 职责 |
|------|------|
| `core/AnalysisService.java` | 编排引擎，控制分析流程（输入解析→规划→取证→推理→报告） |
| `agent/SupervisorAgent.java` | 总控推理引擎（约595行），包含 `plan()`、`evaluateHypothesis()`、`diagnose()` |
| `evidence/EvidenceBoard.java` | 证据板接口 |
| `model/HypothesisEvaluation.java` | 假设评估结果（status, confidence, nextTasks） |
| `model/ReasoningState.java` | 推理状态（hypotheses, tasks, reasoningNote） |
| `model/FinalDiagnosis.java` | 最终诊断结果 |

### ToolAgents

| Agent | 取证目标 | 工具 |
|-------|---------|------|
| LogAgent | Loki 日志 | LokiQueryTool |
| CodeAgent | 代码仓库 | CommandRunner (ripgrep, sed, nl) |
| DatabaseAgent | MySQL 状态 | ContainerCliTool |
| RedisAgent | Redis 状态 | ContainerCliTool |
| JvmOomAgent | JVM/OOM 证据 | MAT summary / jcmd |

## 开发命令

### 后端构建

```bash
cd faultscope-server
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn spring-boot:run
```

### 前端开发

```bash
cd faultscope-web
npm install
npm run dev
```

### 演示服务

```bash
cd faultscope-demo-service
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn spring-boot:run
```

### 触发演示

```bash
# 重置数据
curl -s -X POST http://localhost:8090/demo/reset

# 触发 MySQL 锁超时
curl -s -X POST http://localhost:8090/demo/mysql-transaction-timeout

# 提交给分析助手
curl -s -X POST http://localhost:8080/api/analysis-tasks \
  -H 'Content-Type: application/json' \
  -d '{"input":"错误日志内容..."}'
```

## 配置

本地配置（不提交到 Git）：

```bash
cp faultscope-server/config/application-local.properties.example \
   faultscope-server/config/application-local.properties
```

关键配置项：
- `ai.base-url` - LLM API 地址
- `ai.api-key` - API Key
- `ai.model` - 模型名称
- `code-search.repo-url` - 代码仓库地址
- `knowledge.directory` - 知识库目录

## 重构计划（进行中）

### Phase 1: 新增核心组件
- [x] 创建 CLAUDE.md
- [ ] 实现 `Evaluator` 组件（分层评分）
- [ ] 实现 `KnowledgeGraph` 组件（假设路由）
- [ ] 实现 `Planner` 组件（从 SupervisorAgent 提取）

### Phase 2: 重构现有组件
- [ ] 重构 `SupervisorAgent`（简化 prompt，调用 Planner/Evaluator）
- [ ] 重构 `ToolAgents`（迭代探索模式）
- [ ] 简化 `AnalysisService`（提取假设路由逻辑）

### Phase 3: 前端适配
- [ ] 诊断结果页改版（支持假设列表、证据链、评分）
- [ ] 诊断过程可视化（多轮迭代 trace）

## 新增组件设计

### Evaluator 设计

```java
public class EvaluatorResult {
    String hypothesisId;
    List<EvidenceScore> evidenceScores;  // 每条证据的 relevance + strength
    double score;         // 0-100
    String verdict;        // SUPPORTED / REFUTED / INSUFFICIENT
    double confidence;
    String reasoningNote;
}

public enum Relevance { DIRECT, INDIRECT, NEUTRAL, CONTRADICT }
public enum Strength { STRONG, MODERATE, WEAK }
```

评估流程：
1. **Layer 1 (Base)**: 通用评估结构（写死 prompt）
2. **Layer 2 (Domain)**: 从 KnowledgeGraph 注入领域评估标准（动态）
3. **Layer 3 (Evidence Meta)**: 根据本次证据类型调整权重（动态）

### KnowledgeGraph 设计

```java
public class KnowledgeGraph {
    // 精确匹配
    Optional<HypothesisSet> match(Signals signals);

    // 模糊匹配（父类继承）
    Optional<HypothesisSet> matchParent(Signals signals);

    // 通用假设池
    HypothesisSet universalPool();

    // Fallback 层级
    FallbackLayer getFallbackLayer(Signals signals);
}
```

## API 端点

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/api/analysis-tasks` | 创建分析任务 |
| GET | `/api/analysis-tasks/{id}` | 查询任务状态 |
| GET | `/api/analysis-tasks/{id}/report` | 获取分析报告 |
