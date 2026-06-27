# LogSummarizer

Spring Boot microservice that takes a batch of application logs and uses Gemini to
generate a human-readable summary of anomalies, recurring errors, and a recommendation.

## Stack

- Java 21, Spring Boot 4.1
- Spring WebFlux (reactive WebClient calls out to Gemini)
- Gemini API (`gemini-2.5-flash`)

## Prerequisites

- JDK 21+
- A Gemini API key from [Google AI Studio](https://aistudio.google.com/apikey)

## Setup

Set your API key as an environment variable before running anything.

**Linux / macOS**
```bash
export GEMINI_API_KEY=your-key-here
```

**Windows (PowerShell)**
```powershell
$env:GEMINI_API_KEY = "your-key-here"
```

**Windows (cmd)**
```cmd
set GEMINI_API_KEY=your-key-here
```

If you're running from an IDE instead of a terminal, set it in the run config's
environment variables (IntelliJ: Run > Edit Configurations > Environment variables),
since the IDE won't pick up a variable exported in a separate terminal.

## Run it

```bash
./mvnw spring-boot:run
```

## Build a jar

```bash
./mvnw clean package
```

This produces an executable jar at `target/LogSummarizer-0.0.1-SNAPSHOT.jar`. Run it with:

```bash
java -jar target/LogSummarizer-0.0.1-SNAPSHOT.jar
```

`GEMINI_API_KEY` still needs to be set in the environment running the jar — it's not baked
into the build.

To skip running tests during the build (e.g. for a quick local jar):

```bash
./mvnw clean package -DskipTests
```

## Try it

```bash
curl -X POST http://localhost:8080/api/summarize-logs \
  -H "Content-Type: application/json" \
  -d '[
    {"timestamp":"2025-10-15T10:00:05Z","level":"ERROR","service":"payment-service","message":"Database connection timed out after 3001ms"},
    {"timestamp":"2025-10-15T10:00:09Z","level":"ERROR","service":"payment-service","message":"Database connection timed out after 3005ms"},
    {"timestamp":"2025-10-15T10:00:15Z","level":"ERROR","service":"auth-service","message":"User login failed: upstream timeout"}
  ]'
```

Response:

```json
{
  "summary": "A potential database connectivity issue in payment-service is causing cascading failures, also affecting auth-service login.",
  "key_error_signatures": ["Database connection timed out", "User login failed: upstream timeout"],
  "recommendation": "Investigate database load and network latency for payment-service; check if auth-service depends on the same database."
}
```

## Architecture

```
Controller -> AiLogAnalyzerService (interface) -> GeminiLogAnalyzerService (impl)
```

`AiLogAnalyzerService` is the abstraction the controller depends on. Switching from Gemini to
another provider later just means writing a new implementation of that interface — no
changes needed in the controller or DTOs.

```
dtos/         - public API contract (LogEntry, LogSummaryResponse)
dtos/gemini/  - Gemini's response shape, only used inside the service impl
service/      - AiLogAnalyzerService interface
serviceImpl/  - GeminiLogAnalyzerService
config/       - GeminiProperties (api key/model/url from env, nothing hardcoded)
exception/    - AiAnalysisException + a global handler for clean error responses
```

Why WebFlux instead of MVC: the request is mostly spent waiting on Gemini's response, not
doing local work. Non-blocking I/O handles that kind of load better than tying up a thread
per request for the whole call.

Gemini wraps its actual answer inside `candidates[0].content.parts[0].text`, as a string that's
often also wrapped in a ` ```json ` fence. `GeminiResponse` models that envelope so nothing
outside `GeminiLogAnalyzerService` has to know about it — callers only ever see
`LogSummaryResponse`. `parseAiResponse` strips the markdown fence before parsing, since the
model isn't 100% consistent about leaving it out even when asked to.

## Prompt

The prompt lives in `src/main/resources/prompt-template.txt`, not in code. It's loaded once
at startup and `{{LOG_DATA}}` gets replaced with the actual logs as JSON. Editing the wording
or instructions only means editing that file — no Java changes, as long as `{{LOG_DATA}}` and
the JSON output shape stay intact.

It's currently loaded from the classpath. If you want to edit the prompt without rebuilding
the jar, point it at an external file instead:

```java
@Value("file:/etc/log-summarizer/prompt-template.txt") Resource promptResource
```

That still needs a restart to pick up changes, since it's read once in the constructor. For
zero-restart hot-reload, the read would need to move into `buildPrompt()` itself instead of
being cached — not done here, but it's a small change given the `Resource` abstraction.

## Known gaps

- No retry on Gemini API failures
- No size limit on the log batch
- No automated tests yet
- Prompt is read once at startup, not hot-reloadable (see above)