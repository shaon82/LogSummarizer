package com.shaon.LogSummarizer.dtos;

public record LogEntry(String timestamp,
                        String level,
                        String service,
                        String message) {
}
