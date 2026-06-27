# LogSummarizer

AI-powered microservice that analyzes a batch of application logs and returns a structured,
human-readable summary of anomalies, recurring errors, and recommended next steps.

## Tech Stack

- Java 21, Spring Boot 4.1 (Spring Framework 7, Jackson 3)
- Spring WebFlux / WebClient (reactive, non-blocking call to the AI provider)
- Google Gemini API (`gemini-2.5-flash`) as the LLM backend

### Why Spring WebFlux (and not Spring MVC + RestTemplate)

This service's main job, per request, is to make a network call to an external AI provider
and wait for it to respond. That wait is mostly idle time — the thread isn't doing CPU work,
it's just blocked waiting on I/O. Two ways to handle that:

- **Spring MVC (servlet, blocking)**: each incoming request occupies one thread from the
  servlet thread pool for the *entire* duration of the Gemini call. Under load, with a slow
  upstream AI call (often 1-5+ seconds), threads pile up waiting and the pool exhausts quickly.
- **Spring WebFlux (reactive, non-blocking)**: the request is handled by a small, fixed number
  of event-loop threads. While waiting for Gemini's response, the thread is released back to
  handle other requests instead of blocking. This scales much better when the bottleneck is
  an external API call rather than local computation.

Since this service is fundamentally "receive logs → call a slow external API → return its
result" — i.e. I/O-bound, not CPU-bound — WebFlux/WebClient is the natural fit. It's also why
`AiLogAnalyzerService.analyzeLogs` returns `Mono<LogSummaryResponse>` instead of a plain
`LogSummaryResponse`: the reactive type is threaded through the whole call chain
(Controller → Service → WebClient) so the non-blocking behavior isn't lost partway through.

## Prerequisites

- **JDK 21** or newer ([Adoptium Temurin](https://adoptium.net/) or any distribution)
- **Maven** (the bundled `mvnw` / `mvnw.cmd` wrapper is included, so a separate Maven install is optional)
- **A Google Gemini API key** — get one from [Google AI Studio](https://aistudio.google.com/apikey)
- Port `8080` free on your machine (or override with `server.port` in `application.yml`)

## Running the Application

The application reads the Gemini API key from the `GEMINI_API_KEY` environment variable
(see `src/main/resources/application.yml`). **This must be set before starting the app** —
there is no key hardcoded anywhere in the source.

### Linux / macOS

```bash
export GEMINI_API_KEY=your-key-here
./mvnw spring-boot:run
```

`export` sets the variable for the current shell session only. To make it permanent, add the
`export` line to `~/.bashrc` / `~/.zshrc` and restart your terminal.

### Windows (PowerShell)

```powershell
$env:GEMINI_API_KEY = "your-key-here"
.\mvnw.cmd spring-boot:run
```

`$env:GEMINI_API_KEY` sets it only for the current PowerShell session. For a permanent
variable available in every new terminal/IDE run, use:

```powershell
setx GEMINI_API_KEY "your-key-here"
```

(after `setx`, open a **new** terminal window for it to take effect — it won't apply to the
one you ran it in.)

### Windows (Command Prompt / cmd.exe)

```cmd
set GEMINI_API_KEY=your-key-here
mvnw.cmd spring-boot:run
```

### Running from an IDE (IntelliJ / Eclipse / VS Code)

Setting the variable in a terminal does **not** make it visible to an application launched
from inside your IDE, since the IDE process doesn't inherit that shell's environment unless
it was started from it. Instead, set it directly in the run configuration:

- **IntelliJ IDEA**: Run → Edit Configurations → select the Spring Boot run config →
  "Environment variables" field → add `GEMINI_API_KEY=your-key-here`
- **VS Code**: add an `"env"` entry under the relevant configuration in `.vscode/launch.json`
- **Eclipse**: Run → Run Configurations → Environment tab → New → name `GEMINI_API_KEY`

### Verifying it's running

```bash
curl http://localhost:8080/api/summarize-logs -X POST -H "Content-Type: application/json" -d "[]"
```

A `400 Bad Request` response means the app is up and the empty-list guard is working. If
instead every real request returns a `502 Bad Gateway`, see Troubleshooting below.

### Troubleshooting

| Symptom | Likely cause |
|---|---|
| Every request returns `502 Bad Gateway` | `GEMINI_API_KEY` not set, invalid/expired, or not picked up by the IDE run config |
| `Cannot resolve symbol` errors in the IDE around Jackson classes | Re-import/reload the Maven project — Spring Boot 4 ships Jackson 3, whose package names (`tools.jackson.*`) differ from Jackson 2 (`com.fasterxml.jackson.*`) |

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

### Changing the prompt

The prompt text lives entirely in `prompt-template.txt`, not hardcoded in
`GeminiLogAnalyzerService` — the service only does `promptTemplate.replace("{{LOG_DATA}}", logsJson)`
on whatever it loaded. So the wording, tone, or analysis instructions can be edited in that
file alone, with no Java code changes, as long as the `{{LOG_DATA}}` placeholder and the JSON
output shape (matching `LogSummaryResponse`) are preserved.

Currently the file is loaded once at startup from the classpath
(`@Value("classpath:prompt-template.txt")`), via Spring's `Resource` abstraction. That
abstraction is what makes the source swappable later without touching the service logic —
`Resource` can equally point at a file on disk, a URL, or anything else Spring can resolve,
not just the classpath. For example, pointing it at an external file path instead:

```java
@Value("file:/etc/log-summarizer/prompt-template.txt") Resource promptResource
```

would let the prompt be edited on the server without rebuilding or redeploying the jar — only
a restart to re-read the file, since it's currently loaded once in the constructor. Taking it
further, to pick up edits **without even a restart** (true runtime hot-reload), the file read
would need to move out of the constructor and into `buildPrompt()` itself (re-reading the
resource per request, or on a cache with a short TTL/file-watcher) instead of caching it once
in `this.promptTemplate`. That's a reasonable next step if the prompt is expected to be tuned
frequently in production without redeploying — it isn't implemented here to keep the example
focused, but the `Resource`-based design means it's a small, contained change.

## Known Limitations / Possible Next Steps

- No retry/backoff on transient Gemini API failures (would add `.retryWhen(...)` on the WebClient call).
- No request size limit on the log batch — a very large payload would produce a very large prompt.
- No automated tests included yet (would mock `WebClient` to test `parseAiResponse` against
  sample Gemini payloads, including the markdown-fenced case).
- `gemini-2.5-flash` is hardcoded as the default model in config; could be made request-overridable.
- Prompt template is read once at startup; true runtime hot-reload (editing the prompt with
  zero restart) would need the file read moved from the constructor into the per-request path
  (see "Changing the prompt" above).