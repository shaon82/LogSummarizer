package com.shaon.LogSummarizer.serviceImpl;

import com.shaon.LogSummarizer.config.GeminiProperties;
import com.shaon.LogSummarizer.dtos.LogEntry;
import com.shaon.LogSummarizer.dtos.LogSummaryResponse;
import com.shaon.LogSummarizer.dtos.gemini.GeminiResponse;
import com.shaon.LogSummarizer.exception.AiAnalysisException;
import com.shaon.LogSummarizer.service.AiLogAnalyzerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Service
public class GeminiLogAnalyzerService implements AiLogAnalyzerService {

    private final Logger log = LoggerFactory.getLogger(GeminiLogAnalyzerService.class);

    private final WebClient webClient;
    private final ObjectMapper objectMapper;
    private final GeminiProperties geminiProperties;
    private final String promptTemplate;

    public GeminiLogAnalyzerService(
            WebClient.Builder webClientBuilder,
            ObjectMapper objectMapper,
            GeminiProperties geminiProperties,
            @Value("classpath:prompt-template.txt") Resource promptResource) throws IOException {

        this.webClient = webClientBuilder.baseUrl(geminiProperties.baseUrl()).build();
        this.objectMapper = objectMapper;
        this.geminiProperties = geminiProperties;
        this.promptTemplate = StreamUtils.copyToString(promptResource.getInputStream(), StandardCharsets.UTF_8);
    }

    @Override
    public Mono<LogSummaryResponse> analyzeLogs(List<LogEntry> logs) {
        return Mono.fromCallable(() -> buildPrompt(logs))
                .flatMap(this::callGeminiApi);
    }

    private String buildPrompt(List<LogEntry> logs) {
        try {
            String logsJson = objectMapper.writeValueAsString(logs);
            return promptTemplate.replace("{{LOG_DATA}}", logsJson);
        } catch (JacksonException e) {
            throw new AiAnalysisException("Failed to serialize logs to JSON for prompt", e);
        }
    }

    private Mono<LogSummaryResponse> callGeminiApi(String finalPrompt) {
        var requestBody = createGeminiRequestBody(finalPrompt);
        System.out.println(geminiProperties.baseUrl()+"/"+geminiProperties.model()+":generateContent");

        return webClient.post()
                .uri(uriBuilder -> uriBuilder
                        .path("/v1beta/models/{model}:generateContent")
                        .queryParam("key", geminiProperties.key())
                        .build(geminiProperties.model()))
                .bodyValue(requestBody)
                .retrieve()
                .onStatus(
                        HttpStatusCode::isError,
                        response -> response.bodyToMono(String.class)
                                .flatMap(body -> {
                                    log.error("Gemini Error Response:{}", body);
                                    return Mono.error(new RuntimeException(body));
                                })
                )
                .bodyToMono(String.class)
                .doOnNext(System.out::println)
                .map(this::parseAiResponse);
    }

    private Object createGeminiRequestBody(String text) {
        return Map.of("contents", List.of(
                Map.of("parts", List.of(
                        Map.of("text", text)
                ))
        ));
    }

    private LogSummaryResponse parseAiResponse(String aiRawResponse) {
        try {
            GeminiResponse geminiResponse = objectMapper.readValue(aiRawResponse, GeminiResponse.class);

            String rawText = geminiResponse.candidates().stream()
                    .findFirst()
                    .map(GeminiResponse.Candidate::content)
                    .map(GeminiResponse.Content::parts)
                    .flatMap(parts -> parts.stream().findFirst())
                    .map(GeminiResponse.Part::text)
                    .orElseThrow(() -> new AiAnalysisException("Gemini response had no content parts"));

            String cleanJson = stripMarkdownFence(rawText);
            return objectMapper.readValue(cleanJson, LogSummaryResponse.class);

        } catch (JacksonException e) {
            throw new AiAnalysisException("Failed to parse AI JSON response: " + aiRawResponse, e);
        }
    }

    private String stripMarkdownFence(String text) {
        String trimmed = text.trim();
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.replaceFirst("^```(json)?", "");
            trimmed = trimmed.replaceFirst("```$", "");
        }
        return trimmed.trim();
    }
}