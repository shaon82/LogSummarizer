# LogSummarizer

AI-powered microservice that analyzes a batch of application logs and returns a structured,
human-readable summary of anomalies, recurring errors, and recommended next steps.

## Tech Stack

- Java 21, Spring Boot 4.1 (Spring Framework 7, Jackson 3)
- Spring WebFlux / WebClient (reactive, non-blocking call to the AI provider)
- Google Gemini API (`gemini-2.5-flash`) as the LLM backend

## Running

```bash
export GEMINI_API_KEY=your-key-here
./mvnw spring-boot:run
```

### Example request

```bash
curl -X POST http://localhost:8080/api/summarize-logs \
  -H "Content-Type: application/json" \
  -d '[
    {"timestamp":"2025-10-15T10:00:05Z","level":"ERROR","service":"payment-service","message":"Database connection timed out after 3001ms"},
    {"timestamp":"2025-10-15T10:00:09Z","level":"ERROR","service":"payment-service","message":"Database connection timed out after 3005ms"},
    {"timestamp":"2025-10-15T10:00:15Z","level":"ERROR","service":"auth-service","message":"User login failed: upstream timeout"}
  ]'
```

### Example response

```json
{
  "summary": "A potential database connectivity issue in payment-service is causing cascading failures, also affecting auth-service login.",
  "key_error_signatures": [
    "Database connection timed out",
    "User login failed: upstream timeout"
  ],
  "recommendation": "Investigate database load and network latency for payment-service; check if auth-service depends on the same database."
}
```

## Architecture

```
Controller -> AiLogAnalyzerService (interface) -> GeminiLogAnalyzerService (impl)
```

The controller and the rest of the application depend only on the `AiLogAnalyzerService`
interface, never on `GeminiLogAnalyzerService` directly. Swapping Gemini for OpenAI, Claude,
or a local model means writing one new class that implements the interface and wiring it in
with `@Service` / `@Primary` — no changes to the controller, DTOs, or calling code.

```
dtos/             - public API contract (LogEntry, LogSummaryResponse)
dtos/gemini/       - Gemini-specific response shape, isolated to the AI integration layer
service/           - AiLogAnalyzerService interface (the abstraction)
serviceImpl/       - GeminiLogAnalyzerService (the current implementation)
config/            - GeminiProperties (externalized config, no hardcoded secrets)
exception/         - AiAnalysisException + global handler
```

### Why a separate `gemini` DTO package

Gemini's raw response is wrapped in `candidates[0].content.parts[0].text`, where the actual
JSON we care about is itself a *string* inside that structure (and is often wrapped in a
` ```json ` markdown fence by the model). `GeminiResponse` models that envelope and is only
ever used inside `GeminiLogAnalyzerService`. Nothing outside the AI integration layer knows
Gemini's response shape exists — callers only ever see `LogSummaryResponse`.

### Error handling

`GeminiLogAnalyzerService` wraps both serialization failures and unparseable AI responses in
a single `AiAnalysisException`, which a `@RestControllerAdvice` translates into a `502 Bad
Gateway` with a clean JSON error body, instead of leaking a raw stack trace to the client.

### Configuration

API key, model name, and base URL are externalized via `GeminiProperties`
(`@ConfigurationProperties(prefix = "gemini.api")`), bound from environment variables /
`application.yml`. Nothing is hardcoded in source.

## Prompt Design

The prompt (`src/main/resources/prompt-template.txt`) is built with the following goals:

1. **Context**: tells the model it's a DevOps assistant analyzing logs, not a generic chatbot.
2. **Specific analysis instructions**: explicitly asks for recurring errors, frequency spikes,
   and causal relationships between events — not just "summarize this".
3. **Strict output contract**: asks for a single JSON object with no markdown fences and no
   commentary, with field names that match `LogSummaryResponse` exactly. The model is not
   perfectly reliable about omitting code fences, so `GeminiLogAnalyzerService` defensively
   strips a leading/trailing ` ``` ` or ` ```json ` fence before parsing, regardless of what
   the model actually returns.

## Known Limitations / Possible Next Steps

- No retry/backoff on transient Gemini API failures (would add `.retryWhen(...)` on the WebClient call).
- No request size limit on the log batch — a very large payload would produce a very large prompt.
- No automated tests included yet (would mock `WebClient` to test `parseAiResponse` against
  sample Gemini payloads, including the markdown-fenced case).
- `gemini-2.5-flash` is hardcoded as the default model in config; could be made request-overridable.
