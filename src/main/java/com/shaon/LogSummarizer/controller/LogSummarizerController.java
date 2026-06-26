package com.shaon.LogSummarizer.controller;

import com.shaon.LogSummarizer.dtos.LogEntry;
import com.shaon.LogSummarizer.dtos.LogSummaryResponse;
import com.shaon.LogSummarizer.service.AiLogAnalyzerService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;

@RestController
@RequestMapping("/api")
public class LogSummarizerController {

    private final AiLogAnalyzerService aiLogAnalyzerService;

    public LogSummarizerController(AiLogAnalyzerService aiLogAnalyzerService) {
        this.aiLogAnalyzerService = aiLogAnalyzerService;
    }

    @PostMapping("/summarize-logs")
    public Mono<ResponseEntity<LogSummaryResponse>> summarizeLogs(@RequestBody List<LogEntry> logs) {
        if (logs == null || logs.isEmpty()) {
            return Mono.just(ResponseEntity.badRequest().build());
        }
        return aiLogAnalyzerService.analyzeLogs(logs)
                .map(ResponseEntity::ok);
    }
}
