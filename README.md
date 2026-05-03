# FaultScope AI

FaultScope AI 是一个面向 Java 生产故障的根因分析智能体平台。它采用 **Supervisor 主推理 + ToolAgent 真实取证 + EvidenceBoard 证据板** 的架构：总控 Agent 负责假设、规划、交叉验证和最终归因，日志、MySQL、Redis、代码仓库、JVM 等工具 Agent 只负责执行安全取证并返回事实证据。

## 模块结构

```text
faultscope-ai
├── faultscope-server        # Spring Boot 后端和诊断编排引擎
├── faultscope-web           # React/Vite 前端，通过 Maven 接入聚合构建
├── faultscope-demo-service  # 可产生事务超时日志的 Java demo 服务
└── infra                    # Podman/Loki/ops-bastion/GitLab 配置
```

根目录是 Maven 聚合工程，已在 `.mvn/maven.config` 固定本地 Maven 仓库：

```bash
-Dmaven.repo.local=/Users/sie/mavenRepository
```

## 一键构建

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn clean package
```

只构建后端：

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn -pl faultscope-server test
```

只构建前端：

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn -pl faultscope-web package
```

## 本地运行

启动 Loki：

```bash
cd infra
podman compose -f podman-compose.yml up -d loki
```

启动后端：

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn -pl faultscope-server spring-boot:run
```

启动 demo 服务：

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
/private/tmp/apache-maven-3.9.11/bin/mvn -pl faultscope-demo-service spring-boot:run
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

## 代码检索

`CodeAgent` 不依赖 GitLab/Gitee/GitHub MCP。配置仓库 URL 后，它会用标准 `git` 拉取指定版本到本地缓存，再扫描 Java 源码：

```properties
code-search.repo-url=https://github.com/your-org/your-repo.git
code-search.ref=main
code-search.cache-dir=${user.home}/.faultscope/repos
```

也可以指向本地 demo 仓库：

```bash
/private/tmp/apache-maven-3.9.11/bin/mvn -pl faultscope-server spring-boot:run \
  -Dspring-boot.run.arguments="--code-search.repo-url=file:///path/to/faultscope-demo-service --code-search.ref=main"
```

## Demo 验证流程

触发 demo 事务超时：

```bash
curl -s http://localhost:8090/demo/mysql-transaction-timeout
```

查询 Loki：

```bash
curl -s -G http://localhost:3100/loki/api/v1/query_range \
  --data-urlencode 'query={app="faultscope-demo-service"} |= "Transaction timed out"' \
  --data-urlencode 'limit=5'
```

提交给分析助手：

```bash
curl -s -X POST http://localhost:8080/api/analysis-tasks \
  -H 'Content-Type: application/json' \
  -d '{"input":"2026-05-03 01:23:45.912 ERROR faultscope-demo-service traceId=txn-demo-20260503-001 org.springframework.transaction.TransactionTimedOutException: Transaction timed out Caused by: java.sql.SQLException: Lock wait timeout exceeded"}'
```

## Podman 容器化

本地 MySQL/Redis 默认复用已有容器：

- MySQL：`Mysql8`，`root/root`
- Redis：`Redis`，无密码

启动基础设施：

```bash
cd infra
podman compose -f podman-compose.yml up -d loki ops-bastion
```

启动应用容器：

```bash
cd infra
podman compose -f podman-compose.yml --profile app up -d --build
```

GitLab 较重，默认不启动。需要时：

```bash
cd infra
podman compose -f podman-compose.yml --profile gitlab up -d gitlab
```
