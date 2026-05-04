package com.example.exceptionagent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ExceptionAgentApplication {

	public static void main(String[] args) {
		SpringApplication.run(ExceptionAgentApplication.class, args);
	}

}
