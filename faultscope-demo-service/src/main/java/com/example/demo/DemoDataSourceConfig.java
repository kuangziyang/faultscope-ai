package com.example.demo;

import com.alibaba.druid.pool.DruidDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

@Configuration
public class DemoDataSourceConfig {
    @Bean(destroyMethod = "close")
    public DataSource dataSource(
            @Value("${demo.datasource.url}") String url,
            @Value("${demo.datasource.username}") String username,
            @Value("${demo.datasource.password}") String password,
            @Value("${demo.datasource.driver-class-name}") String driverClassName,
            @Value("${demo.datasource.initial-size:1}") int initialSize,
            @Value("${demo.datasource.min-idle:1}") int minIdle,
            @Value("${demo.datasource.max-active:8}") int maxActive,
            @Value("${demo.datasource.max-wait:5000}") long maxWait,
            @Value("${demo.datasource.remove-abandoned:true}") boolean removeAbandoned,
            @Value("${demo.datasource.remove-abandoned-timeout:10}") int removeAbandonedTimeout,
            @Value("${demo.datasource.log-abandoned:true}") boolean logAbandoned,
            @Value("${demo.datasource.time-between-eviction-runs-millis:1000}") long timeBetweenEvictionRunsMillis
    ) {
        DruidDataSource dataSource = new DruidDataSource();
        dataSource.setUrl(url);
        dataSource.setUsername(username);
        dataSource.setPassword(password);
        dataSource.setDriverClassName(driverClassName);
        dataSource.setInitialSize(initialSize);
        dataSource.setMinIdle(minIdle);
        dataSource.setMaxActive(maxActive);
        dataSource.setMaxWait(maxWait);
        dataSource.setValidationQuery("select 1");
        dataSource.setTestWhileIdle(true);
        dataSource.setTestOnBorrow(false);
        dataSource.setTestOnReturn(false);
        dataSource.setRemoveAbandoned(removeAbandoned);
        dataSource.setRemoveAbandonedTimeout(removeAbandonedTimeout);
        dataSource.setLogAbandoned(logAbandoned);
        dataSource.setTimeBetweenEvictionRunsMillis(timeBetweenEvictionRunsMillis);
        return dataSource;
    }
}
