package com.example.exceptionagent.tool;

import org.springframework.stereotype.Component;

@Component
public class DemoToolGateway {

    public String knowledge(String input) {
        return "OOM 常见原因包括内存泄漏、一次性加载大结果集、缓存大对象反序列化、流量突增。";
    }

    public String logs(String input) {
        return "10:20:58 exportAll traceId=abc-123 started; 10:21:40 Full GC 激增; 10:21:43 OutOfMemoryError Java heap space.";
    }

    public String code(String input) {
        return "ExportService.exportAll 在第 88 行调用 repository.listAll(query)，随后一次性组装 ExportTaskResult。";
    }

    public String database(String input) {
        return "MySQL 诊断：export_orders 查询条件缺少分页，估算返回 2300000 行，执行时间 41s。";
    }

    public String redis(String input) {
        return "Redis 诊断：used_memory 正常，slowlog 无明显异常，未发现直接缓存击穿证据。";
    }

    public String mat(String input) {
        return "MAT 摘要：ExportTaskResult retained heap 1.8GB，内部 ArrayList 和 byte[] 占主要内存。";
    }
}
