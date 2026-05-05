# Java 资源生命周期类故障知识

## 连接池 abandon / leak detection

常见现象：
- 连接池、线程池或资源池打印 abandon、leak detection、resource timeout、borrowed too long 等日志。
- 日志里通常会包含资源借出位置、owner thread、当前线程状态或检测线程名称。

常见候选根因：
- 代码获取资源后未在正常路径或异常路径释放，例如 JDBC Connection、Statement、ResultSet、InputStream、Lock 未 close/unlock。
- 资源会释放，但业务逻辑、SQL、外部调用、锁等待或同步阻塞导致持有时间超过连接池阈值。
- 连接池或资源池阈值配置过短，正常业务耗时被误判为泄漏。
- 下游数据库慢 SQL、锁等待、连接数耗尽导致应用线程长时间持有连接。
- 异常被吞掉或提前 return，导致 finally/try-with-resources 没有覆盖全部路径。

取证建议：
- 代码侧优先检查借出资源的业务栈帧附近是否使用 try-with-resources、finally close、事务边界和异常路径清理。
- 配置侧检查 removeAbandoned、removeAbandonedTimeout、logAbandoned、maxWait、maxActive 等阈值。
- 日志侧检查同一服务、线程、traceId、logger 和时间窗口内是否有 SQL 超时、锁等待、外部依赖超时或重复 abandon。
- 数据库侧检查 processlist、innodb_trx、锁等待、慢 SQL、连接数和长事务。

判断原则：
- 只看到 abandon 或 leak 日志属于现象或机制证据，不能单独证明根因。
- 如果代码事实显示资源借出后没有 close 或异常路径缺失清理，才支持"资源未释放"假设。
- 如果代码有可靠释放逻辑，但日志或数据库事实显示持有期间有慢 SQL/锁等待/阻塞，才支持"持有时间过长"假设。
- 如果业务耗时合理但阈值明显偏小，才支持"配置阈值不合理"假设。
