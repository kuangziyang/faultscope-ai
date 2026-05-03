package com.example.exceptionagent.tool;

public record CommandRequest(String kind, String command, String since, int limit) {
    public static CommandRequest mysql(String sql) {
        return new CommandRequest("mysql", sql, "", 0);
    }

    public static CommandRequest redis(String command) {
        return new CommandRequest("redis", command, "", 0);
    }

    public static CommandRequest logcli(String query, String since, int limit) {
        return new CommandRequest("logcli", query, since, limit);
    }
}
