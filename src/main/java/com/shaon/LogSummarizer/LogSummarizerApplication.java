package com.shaon.LogSummarizer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class LogSummarizerApplication {

    public static void main(String[] args) {
        SpringApplication.run(LogSummarizerApplication.class, args);
    }
}
