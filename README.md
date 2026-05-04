# FaultScope AI

FaultScope AI 是一个面向 Java 生产故障的根因分析智能体平台。它采用 **Supervisor 主推理 + ToolAgent 真实取证 + EvidenceBoard 证据板** 的架构：总控 Agent 负责假设、规划、交叉验证和最终归因，日志、MySQL、Redis、代码仓库、JVM 等工具 Agent 只负责执行安全取证并返回事实证据。

## 模块结构

```text
faultscope-ai
├── faultscope-server        # Spring Boot 后端和诊断编排引擎
├── faultscope-web           # React/Vite 前端，使用 npm 独立构建和运行
└── faultscope-demo-service  # 真实 MySQL 锁等待超时 demo 服务
```

这只是一个普通目录，不是 Maven 聚合工程。后端和 demo 服务各自是独立 Maven 项目，前端用 `npm` 独立管理。各自的 Maven 本地仓库配置都固定在各自工程内的 `.mvn/maven.config`：

```bash
-Dmaven.repo.local=/Users/sie/mavenRepository
```

## 构建

后端：

```bash
cd faultscope-server
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn test
```

demo 服务：

```bash
cd faultscope-demo-service
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn test
```

## 本地运行

启动 Loki。仓库不包含基础设施目录，若你保留了本地 workbench，可以用：

```bash
cd /Users/sie/work/ai_workspace/异常分析Agent/faultscope-ai-workbench/infra
podman compose -f podman-compose.yml up -d loki
```

或者自行启动一个监听 `3100` 端口的 Loki。

启动后端：

```bash
cd faultscope-server
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn spring-boot:run
```

启动 demo 服务：

```bash
cd faultscope-demo-service
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn spring-boot:run
```

demo 服务会连接本地 MySQL：

```properties
spring.datasource.url=jdbc:mysql://localhost:3306/faultscope_demo?createDatabaseIfNotExist=true
spring.datasource.username=root
spring.datasource.password=root
```

启动前端开发服务：

```bash
cd faultscope-web
npm install
npm run dev
```

访问：

- 前端：`http://localhost:5173`
- 后端：`http://localhost:8080`
- demo 服务：`http://localhost:8090`
- Loki：`http://localhost:3100`

## 模型配置

后端支持 OpenAI-compatible 接口。真实 key 放在本地配置文件，不要提交到 GitHub：

```text
faultscope-server/config/application-local.properties
```

可以从示例文件复制一份：

```bash
cp faultscope-server/config/application-local.properties.example \
   faultscope-server/config/application-local.properties
```

示例：

```properties
ai.base-url=https://dashscope.aliyuncs.com/compatible-mode/v1
ai.api-key=replace-with-your-key
ai.model=qwen-plus
```

## 真实取证输入

知识库目录默认读取：

```properties
knowledge.directory=../../faultscope-ai-workbench/demo
```

JVM/MAT 取证支持二选一：

```properties
jvm.mat-summary-file=/path/to/mat-summary.txt
jvm.jcmd-pid=12345
```

如果这两项都不配置，工具 Agent 只会返回“未配置真实输入”，不会编造摘要。

## 代码检索

`CodeAgent` 不依赖 GitLab/Gitee/GitHub MCP。配置仓库 URL 后，它会用标准 `git` 拉取指定版本到本地缓存，再扫描 Java 源码：

```properties
code-search.repo-url=https://github.com/your-org/your-repo.git
code-search.ref=main
code-search.cache-dir=${user.home}/.faultscope/repos
```

也可以指向本地 demo 仓库：

```bash
cd faultscope-server
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn spring-boot:run \
  -Dspring-boot.run.arguments="--code-search.repo-url=file:///path/to/faultscope-demo-service --code-search.ref=main"
```

## Demo 验证流程

这个 demo 不是 mock 日志。它会连接真实 MySQL，先手动开启一个 JDBC 事务并更新 `order_item`，然后故意不 `commit`/`rollback`/`close`，让另一个提交订单请求更新同一行，最终触发真实的 `Lock wait timeout exceeded`。

准备数据：

```bash
curl -s -X POST http://localhost:8090/demo/reset
```

手动开启并泄漏事务锁：

```bash
curl -s -X POST http://localhost:8090/demo/leak-transaction
```

提交订单，等待约 3 秒后会触发真实 MySQL 锁等待超时：

```bash
curl -s -X POST http://localhost:8090/demo/submit-order
```

返回里的 `log` 字段就是可以提交给分析助手的真实异常日志。

清理泄漏事务：

```bash
curl -s -X POST http://localhost:8090/demo/release-leaked-transaction
```

也可以一键触发完整场景：

```bash
curl -s http://localhost:8090/demo/mysql-transaction-timeout
```

查询 Loki：

```bash
curl -s -G http://localhost:3100/loki/api/v1/query_range \
  --data-urlencode 'query={app="faultscope-demo-service"} |= "Lock wait timeout exceeded"' \
  --data-urlencode 'limit=5'
```

提交给分析助手：

```bash
curl -s -X POST http://localhost:8080/api/analysis-tasks \
  -H 'Content-Type: application/json' \
  -d '{"input":"2026-05-03 01:23:45.912 ERROR faultscope-demo-service traceId=txn-demo-20260503-001 org.springframework.transaction.TransactionTimedOutException: Transaction timed out Caused by: java.sql.SQLException: Lock wait timeout exceeded"}'
```
