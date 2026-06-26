package com.shaon.LogSummarizer.service;

import com.shaon.LogSummarizer.dtos.LogEntry;
import com.shaon.LogSummarizer.dtos.LogSummaryResponse;
import reactor.core.publisher.Mono;

import java.util.List;

public interface AiLogAnalyzerService {

    Mono<LogSummaryResponse> analyzeLogs(List<LogEntry> logs);
}
