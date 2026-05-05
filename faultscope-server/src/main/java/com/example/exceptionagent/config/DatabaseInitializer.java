package com.example.exceptionagent.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class DatabaseInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DatabaseInitializer.class);

    private final JdbcTemplate jdbcTemplate;

    public DatabaseInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        String databaseName = jdbcTemplate.queryForObject("select database()", String.class);
        log.info("数据库初始化开始：database={}", databaseName);
        jdbcTemplate.execute("""
                create table if not exists agent_capability_config (
                    id bigint primary key auto_increment,
                    agent_name varchar(64) not null,
                    config_key varchar(128) not null,
                    config_value text null,
                    description varchar(512) null,
                    updated_at timestamp not null default current_timestamp on update current_timestamp,
                    unique key uk_agent_config (agent_name, config_key)
                )
                """);
        jdbcTemplate.execute("""
                create table if not exists analysis_session (
                    id varchar(64) primary key,
                    title varchar(255) not null,
                    status varchar(32) not null,
                    created_at timestamp not null default current_timestamp,
                    updated_at timestamp not null default current_timestamp
                )
                """);
        jdbcTemplate.execute("""
                create table if not exists analysis_message (
                    id varchar(64) primary key,
                    session_id varchar(64) not null,
                    role varchar(32) not null,
                    content text not null,
                    created_at timestamp not null default current_timestamp,
                    index idx_session_message (session_id, created_at)
                )
                """);
        jdbcTemplate.execute("""
                create table if not exists prompt_template (
                    id bigint primary key auto_increment,
                    template_key varchar(128) not null,
                    title varchar(255) not null,
                    description varchar(512) null,
                    resource_path varchar(255) not null,
                    content mediumtext not null,
                    updated_at timestamp not null default current_timestamp on update current_timestamp,
                    unique key uk_prompt_template (template_key)
                )
                """);
        jdbcTemplate.execute("""
                create table if not exists knowledge_document (
                    id bigint primary key auto_increment,
                    title varchar(255) not null,
                    tags varchar(512) null,
                    summary text null,
                    symptoms mediumtext null,
                    mechanisms mediumtext null,
                    hypotheses mediumtext null,
                    evidence_gaps mediumtext null,
                    investigation_steps mediumtext null,
                    acceptance_criteria mediumtext null,
                    anti_patterns mediumtext null,
                    content mediumtext not null,
                    enabled boolean not null default true,
                    created_at timestamp not null default current_timestamp,
                    updated_at timestamp not null default current_timestamp on update current_timestamp
                )
        """);
        ensureKnowledgeWikiColumns();
        seedKnowledgeDocument();
        backfillKnowledgeWikiCards();
        log.info("数据库初始化完成：database={} tables=agent_capability_config,analysis_session,analysis_message,prompt_template,knowledge_document", databaseName);
    }

    private void seedKnowledgeDocument() {
        Integer count = jdbcTemplate.queryForObject("select count(*) from knowledge_document", Integer.class);
        if (count != null && count > 0) {
            return;
        }
        jdbcTemplate.update("""
                        insert into knowledge_document(title, tags, summary, symptoms, mechanisms,
                                                       hypotheses, evidence_gaps, investigation_steps,
                                                       acceptance_criteria, anti_patterns, content, enabled)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, true)
                        """,
                "Java 资源生命周期类故障",
                "java,druid,connection,leak,abandon,连接池,资源泄露",
                "资源池、连接池或显式资源生命周期相关故障的通用诊断卡片，帮助总控把现象拆成可验证假设。",
                """
                        - 连接池、线程池或资源池打印 abandon、leak detection、borrowed too long、resource timeout 等日志。
                        - 日志通常包含资源借出位置、owner thread、当前线程状态、检测线程或业务栈帧。
                        - 用户输入里可能出现 getConnection、open stackTrace、close、timeout、pool exhausted 等信号。
                        """,
                """
                        这类日志通常说明某个资源从池中借出后，在配置阈值内没有归还。机制本身只说明资源持有时间超过阈值，
                        不直接说明根因。根因可能在代码释放路径、业务耗时、数据库/外部依赖阻塞，或阈值配置之间。
                        """,
                """
                        - 代码获取资源后未在正常路径或异常路径释放。
                        - 资源最终会释放，但 SQL、外部调用、锁等待或同步阻塞导致持有时间超过阈值。
                        - 资源池阈值配置过短，正常业务耗时被误判为泄漏。
                        - 下游数据库慢 SQL、锁等待、连接数耗尽导致应用线程长时间持有资源。
                        """,
                """
                        - 借出资源的业务栈帧附近是否存在可靠释放路径。
                        - 异常路径、提前 return、循环处理、事务边界是否覆盖资源关闭。
                        - 触发时间窗口内是否有慢 SQL、锁等待、外部依赖超时、线程阻塞或连接池耗尽。
                        - 资源池阈值是否和业务正常耗时匹配。
                        """,
                """
                        - 让 CodeAgent 沿业务栈帧查看方法体、调用链、资源获取和释放 API。
                        - 让 CodeAgent 查看配置文件中的资源池阈值、开关和日志参数。
                        - 让 LogAgent 基于服务名、logger、线程名、traceId、异常短语和时间窗口检索关联日志。
                        - 让 DatabaseAgent 在存在数据库信号时检查慢 SQL、锁等待、长事务、连接数和活跃会话。
                        """,
                """
                        - 只看到 abandon/leak 日志只能确认现象或机制，不能单独支持根因。
                        - 如果代码事实显示资源借出后没有 close/unlock 或异常路径缺失清理，才支持资源未释放假设。
                        - 如果代码有可靠释放逻辑，但日志或数据库事实显示慢 SQL、锁等待或阻塞，才支持持有时间过长假设。
                        - 如果业务耗时合理但阈值明显偏小，才支持配置阈值不合理假设。
                        """,
                """
                        - 不要把框架回收日志直接当成最终根因。
                        - 不要因为看到业务栈帧就机械判定代码泄漏；业务栈帧只说明资源借出位置。
                        - 不要把确认现象的日志取证当成证明根因的证据。
                        """,
                """
                        适用范围包括 JDBC Connection、Statement、ResultSet、InputStream、Lock、线程池任务、连接池连接等显式生命周期资源。
                        """);
    }

    private void backfillKnowledgeWikiCards() {
        Integer count = jdbcTemplate.queryForObject("""
                        select count(*) from knowledge_document
                        where title = 'Java 资源生命周期类故障'
                          and (summary is null or summary = '')
                        """, Integer.class);
        if (count == null || count == 0) {
            return;
        }
        jdbcTemplate.update("""
                        update knowledge_document
                        set summary = ?,
                            symptoms = ?,
                            mechanisms = ?,
                            hypotheses = ?,
                            evidence_gaps = ?,
                            investigation_steps = ?,
                            acceptance_criteria = ?,
                            anti_patterns = ?
                        where title = 'Java 资源生命周期类故障'
                          and (summary is null or summary = '')
                        """,
                "资源池、连接池或显式资源生命周期相关故障的通用诊断卡片，帮助总控把现象拆成可验证假设。",
                """
                        - 连接池、线程池或资源池打印 abandon、leak detection、borrowed too long、resource timeout 等日志。
                        - 日志通常包含资源借出位置、owner thread、当前线程状态、检测线程或业务栈帧。
                        """,
                """
                        资源从池中借出后，在配置阈值内没有归还。机制只说明资源持有时间超过阈值，不直接说明根因。
                        """,
                """
                        - 代码获取资源后未在正常路径或异常路径释放。
                        - 资源最终会释放，但 SQL、外部调用、锁等待或同步阻塞导致持有时间超过阈值。
                        - 资源池阈值配置过短，正常业务耗时被误判为泄漏。
                        """,
                """
                        - 借出资源的业务栈帧附近是否存在可靠释放路径。
                        - 触发时间窗口内是否有慢 SQL、锁等待、外部依赖超时、线程阻塞或连接池耗尽。
                        - 资源池阈值是否和业务正常耗时匹配。
                        """,
                """
                        - 让 CodeAgent 沿业务栈帧查看方法体、调用链、资源获取和释放 API。
                        - 让 CodeAgent 查看配置文件中的资源池阈值、开关和日志参数。
                        - 让 LogAgent 基于服务名、logger、线程名、traceId、异常短语和时间窗口检索关联日志。
                        - 让 DatabaseAgent 在存在数据库信号时检查慢 SQL、锁等待、长事务、连接数和活跃会话。
                        """,
                """
                        - 只看到 abandon/leak 日志只能确认现象或机制，不能单独支持根因。
                        - 如果代码事实显示资源借出后没有 close/unlock 或异常路径缺失清理，才支持资源未释放假设。
                        - 如果代码有可靠释放逻辑，但日志或数据库事实显示慢 SQL、锁等待或阻塞，才支持持有时间过长假设。
                        """,
                """
                        - 不要把框架回收日志直接当成最终根因。
                        - 不要因为看到业务栈帧就机械判定代码泄漏；业务栈帧只说明资源借出位置。
                        """);
    }

    private void ensureKnowledgeWikiColumns() {
        addKnowledgeColumnIfMissing("summary", "text null");
        addKnowledgeColumnIfMissing("symptoms", "mediumtext null");
        addKnowledgeColumnIfMissing("mechanisms", "mediumtext null");
        addKnowledgeColumnIfMissing("hypotheses", "mediumtext null");
        addKnowledgeColumnIfMissing("evidence_gaps", "mediumtext null");
        addKnowledgeColumnIfMissing("investigation_steps", "mediumtext null");
        addKnowledgeColumnIfMissing("acceptance_criteria", "mediumtext null");
        addKnowledgeColumnIfMissing("anti_patterns", "mediumtext null");
    }

    private void addKnowledgeColumnIfMissing(String column, String definition) {
        try {
            Integer count = jdbcTemplate.queryForObject("""
                            select count(*)
                            from information_schema.columns
                            where lower(table_name) = 'knowledge_document'
                              and lower(column_name) = ?
                            """,
                    Integer.class, column.toLowerCase());
            if (count == null || count == 0) {
                jdbcTemplate.execute("alter table knowledge_document add column " + column + " " + definition);
            }
        } catch (Exception e) {
            log.debug("知识库 Wiki 字段检查跳过：column={} message={}", column, e.getMessage());
        }
    }
}
