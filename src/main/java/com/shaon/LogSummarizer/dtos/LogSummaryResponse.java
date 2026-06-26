package com.shaon.LogSummarizer.dtos;

import java.util.List;

public record LogSummaryResponse(String summary,
                                  List<String> key_error_signatures,
                                  String recommendation) {
}
