package com.hoangluongtran0309.releaseflow.change;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.RequestOptions;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlock;
import com.anthropic.models.messages.Usage;
import com.hoangluongtran0309.releaseflow.change.AiRequestException.Reason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * The Claude Messages API through the official Java SDK, with Structured Outputs
 * ({@code output_config.format}) enforcing the shared response schema. The SDK's
 * automatic retries are switched off so each change costs exactly one request. API version
 * 2026-10-21, which the SDK sends, takes no temperature, so none is sent and Claude samples
 * with its defaults (ADR-0045).
 */
final class AnthropicChangeClassifier implements AiChangeClassifier, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AnthropicChangeClassifier.class);

    private final String model;
    private final Duration timeout;
    private final AnthropicClient client;
    private final ObjectMapper objectMapper;
    private final AiClassificationParser parser;

    AnthropicChangeClassifier(
            String apiKey,
            String model,
            String baseUrl,
            Duration timeout,
            ObjectMapper objectMapper
    ) {
        this.model = model;
        this.timeout = timeout;
        this.objectMapper = objectMapper;
        this.parser = new AiClassificationParser(objectMapper);
        this.client = AnthropicOkHttpClient.builder()
                .apiKey(apiKey)
                .baseUrl(baseUrl)
                .timeout(timeout)
                .maxRetries(0)
                .build();
    }

    @Override
    public AiProvider provider() {
        return AiProvider.ANTHROPIC;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public AiClassification classify(AiClassificationRequest request) {
        try {
            AiAnswer answer = ask(new AiRequest(
                    AiClassificationPrompt.system(request),
                    AiClassificationPrompt.userMessage(request, objectMapper),
                    AiClassificationPrompt.SCHEMA_NAME,
                    AiClassificationPrompt.responseSchema(request, objectMapper)
            ), timeout);
            return parser.parse(answer.content(), request);
        } catch (AiRequestException exception) {
            throw failure(request, AiChangeClassifier.message(provider(), timeout, exception));
        } catch (AiClassificationException exception) {
            throw failure(request, AiChangeClassifier.message(provider(), timeout,
                    AiRequestException.of(Reason.UNREADABLE)));
        }
    }

    /**
     * Sends one request and returns its complete answer unread. Structured Outputs take a schema
     * with no name, so the request's is not sent.
     *
     * @throws AiRequestException if there is no complete answer
     */
    @Override
    public AiAnswer ask(AiRequest request, Duration limit) {
        AiChangeClassifier.requireNoTransaction();
        Message response = send(request, limit);
        AiUsage usage = usage(response);

        // Check why generation stopped before reading any content.
        Optional<StopReason> stopReason = response.stopReason();
        if (stopReason.isPresent() && StopReason.REFUSAL.equals(stopReason.get())) {
            throw AiRequestException.of(Reason.REFUSED, usage);
        }
        if (stopReason.isEmpty() || !StopReason.END_TURN.equals(stopReason.get())) {
            throw AiRequestException.of(Reason.INCOMPLETE, usage);
        }
        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(TextBlock::text)
                .findFirst()
                .map(text -> new AiAnswer(text, usage))
                .orElseThrow(() -> AiRequestException.of(Reason.UNREADABLE, usage));
    }

    private Message send(AiRequest request, Duration limit) {
        try {
            return client.messages().create(params(request), RequestOptions.builder().timeout(limit).build());
        } catch (AnthropicServiceException exception) {
            throw AiRequestException.httpStatus(exception.statusCode());
        } catch (AnthropicIoException exception) {
            throw AiRequestException.of(causedByTimeout(exception) ? Reason.TIMEOUT : Reason.UNREACHABLE);
        } catch (AnthropicException exception) {
            throw AiRequestException.of(Reason.UNREACHABLE);
        }
    }

    private MessageCreateParams params(AiRequest request) {
        return MessageCreateParams.builder()
                .model(model)
                .maxTokens(AiClassificationPrompt.MAX_OUTPUT_TOKENS)
                .system(request.system())
                .addUserMessage(request.user())
                .outputConfig(OutputConfig.builder()
                        .format(JsonOutputFormat.builder().schema(schema(request)).build())
                        .build())
                .build();
    }

    // Each request brings its own schema; a classification's names the Organization's audiences.
    private JsonOutputFormat.Schema schema(AiRequest request) {
        Map<String, Object> fields = objectMapper.convertValue(request.schema(),
                new TypeReference<Map<String, Object>>() {
                });
        JsonOutputFormat.Schema.Builder schema = JsonOutputFormat.Schema.builder();
        fields.forEach((name, value) -> schema.putAdditionalProperty(name, JsonValue.from(value)));
        return schema.build();
    }

    // Read field by field: the SDK's own accessors throw when a count is missing, and a count that
    // nobody reads must not lose an answer.
    private static AiUsage usage(Message response) {
        Optional<Usage> usage = response._usage().asKnown();
        return new AiUsage(
                usage.flatMap(counts -> counts._inputTokens().asKnown()).orElse(null),
                usage.flatMap(counts -> counts._outputTokens().asKnown()).orElse(null)
        );
    }

    @Override
    public void close() {
        client.close();
    }

    private static AiClassificationException failure(AiClassificationRequest request, String message) {
        log.warn("Anthropic classification of change {} failed: {}", request.changeId(), message);
        return new AiClassificationException(message);
    }

    private static boolean causedByTimeout(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedIOException) {
                return true;
            }
        }
        return false;
    }
}
