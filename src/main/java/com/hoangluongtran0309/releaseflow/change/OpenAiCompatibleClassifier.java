package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.change.AiRequestException.Reason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.OptionalDouble;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The Chat Completions API as served by OpenAI and by DeepSeek. OpenAI enforces the
 * response schema (Structured Outputs); DeepSeek only guarantees a JSON object, so
 * the schema is spelled out in the prompt and checked by the shared parser. A model that
 * refuses the temperature gets the same request once more without it, and none after that
 * (ADR-0039). Each names its output limit its own way (ADR-0049).
 */
final class OpenAiCompatibleClassifier implements AiChangeClassifier {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleClassifier.class);

    private final AiProvider provider;
    private final String model;
    private final OptionalDouble temperature;
    // Set once the model refused the temperature; nothing clears it but a restart.
    private final AtomicBoolean temperatureRefused = new AtomicBoolean();
    private final Duration timeout;
    private final HttpClient httpClient;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final AiClassificationParser parser;

    private OpenAiCompatibleClassifier(
            AiProvider provider,
            String apiKey,
            String model,
            OptionalDouble temperature,
            String baseUrl,
            Duration timeout,
            ObjectMapper objectMapper
    ) {
        this.provider = provider;
        this.model = model;
        this.temperature = temperature;
        this.timeout = timeout;
        this.objectMapper = objectMapper;
        this.parser = new AiClassificationParser(objectMapper);
        this.httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory(timeout))
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .build();
    }

    private JdkClientHttpRequestFactory requestFactory(Duration limit) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(limit);
        return requestFactory;
    }

    static OpenAiCompatibleClassifier openAi(
            String apiKey,
            String model,
            OptionalDouble temperature,
            String baseUrl,
            Duration timeout,
            ObjectMapper objectMapper
    ) {
        return new OpenAiCompatibleClassifier(AiProvider.OPENAI, apiKey, model, temperature, baseUrl, timeout,
                objectMapper);
    }

    static OpenAiCompatibleClassifier deepSeek(
            String apiKey,
            String model,
            OptionalDouble temperature,
            String baseUrl,
            Duration timeout,
            ObjectMapper objectMapper
    ) {
        return new OpenAiCompatibleClassifier(AiProvider.DEEPSEEK, apiKey, model, temperature, baseUrl, timeout,
                objectMapper);
    }

    @Override
    public AiProvider provider() {
        return provider;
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
            throw failure(request, AiChangeClassifier.message(provider, timeout, exception));
        } catch (AiClassificationException exception) {
            throw failure(request, AiChangeClassifier.message(provider, timeout,
                    AiRequestException.of(Reason.UNREADABLE)));
        }
    }

    /**
     * Sends one request and returns its complete answer unread. A refusal of the temperature counts
     * for the process, whatever was asked, and only then is a request sent a second time (ADR-0039).
     *
     * @throws AiRequestException if there is no complete answer
     */
    @Override
    public AiAnswer ask(AiRequest request, Duration limit) {
        AiChangeClassifier.requireNoTransaction();
        RestClient client = limit.equals(timeout)
                ? restClient
                : restClient.mutate().requestFactory(requestFactory(limit)).build();
        return answer(send(client, request, temperature.isPresent() && !temperatureRefused.get()));
    }

    private String send(RestClient client, AiRequest request, boolean withTemperature) {
        try {
            return client.post()
                    .uri("/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody(request, withTemperature))
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException exception) {
            if (withTemperature && refusesTemperature(exception)) {
                temperatureRefused();
                return send(client, request, false);
            }
            throw AiRequestException.httpStatus(exception.getStatusCode().value());
        } catch (ResourceAccessException exception) {
            throw AiRequestException.of(causedByTimeout(exception) ? Reason.TIMEOUT : Reason.UNREACHABLE);
        } catch (RestClientException exception) {
            throw AiRequestException.of(Reason.UNREACHABLE);
        }
    }

    /**
     * A 400 whose {@code error.param} is {@code temperature}, which is how the Chat Completions
     * API names the parameter it refused (ADR-0039). The body is read for this alone.
     */
    private boolean refusesTemperature(RestClientResponseException exception) {
        if (exception.getStatusCode().value() != 400) {
            return false;
        }
        try {
            JsonNode param = objectMapper.readTree(exception.getResponseBodyAsString()).path("error").path("param");
            return param.isString() && "temperature".equals(param.stringValue());
        } catch (JacksonException unreadable) {
            return false;
        }
    }

    private void temperatureRefused() {
        if (temperatureRefused.compareAndSet(false, true)) {
            log.warn("{} model {} refused the temperature, so requests leave it out until ReleaseFlow "
                            + "restarts. Set RELEASEFLOW_AI_TEMPERATURE=default to avoid the first refusal.",
                    provider.getLabel(), model);
        }
    }

    private String requestBody(AiRequest request, boolean withTemperature) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", model);
        // Left out for a model that accepts only its default, or once it refused one.
        if (withTemperature) {
            body.put("temperature", temperature.getAsDouble());
        }
        // OpenAI deprecated max_tokens, and its reasoning models refuse it; DeepSeek has no other.
        body.put(provider == AiProvider.OPENAI ? "max_completion_tokens" : "max_tokens",
                AiClassificationPrompt.MAX_OUTPUT_TOKENS);
        String system = request.system();
        if (provider == AiProvider.OPENAI) {
            body.put("store", false);
            ObjectNode jsonSchema = body.putObject("response_format")
                    .put("type", "json_schema")
                    .putObject("json_schema");
            jsonSchema.put("name", request.schemaName());
            jsonSchema.put("strict", true);
            jsonSchema.set("schema", request.schema());
        } else {
            body.putObject("response_format").put("type", "json_object");
            system = system + "\nRespond with JSON only, matching this JSON schema:\n"
                    + objectMapper.writeValueAsString(request.schema());
        }
        body.putArray("messages")
                .add(objectMapper.createObjectNode().put("role", "system").put("content", system))
                .add(objectMapper.createObjectNode()
                        .put("role", "user")
                        .put("content", request.user()));
        return objectMapper.writeValueAsString(body);
    }

    private AiAnswer answer(String responseBody) {
        final JsonNode response;
        try {
            response = objectMapper.readTree(responseBody == null ? "" : responseBody);
        } catch (JacksonException exception) {
            throw AiRequestException.of(Reason.UNREADABLE);
        }
        AiUsage usage = new AiUsage(
                tokens(response.path("usage").path("prompt_tokens")),
                tokens(response.path("usage").path("completion_tokens"))
        );
        JsonNode choice = response.path("choices").path(0);
        JsonNode message = choice.path("message");
        if (message.path("refusal").isString() && !message.path("refusal").stringValue().isBlank()) {
            throw AiRequestException.of(Reason.REFUSED, usage);
        }
        if (!"stop".equals(choice.path("finish_reason").asString(""))) {
            throw AiRequestException.of(Reason.INCOMPLETE, usage);
        }
        JsonNode content = message.path("content");
        if (!content.isString()) {
            throw AiRequestException.of(Reason.UNREADABLE, usage);
        }
        return new AiAnswer(content.stringValue(), usage);
    }

    private static Long tokens(JsonNode count) {
        return count.isIntegralNumber() && count.canConvertToLong() ? count.longValue() : null;
    }

    private AiClassificationException failure(AiClassificationRequest request, String message) {
        log.warn("{} classification of change {} failed: {}", provider.getLabel(), request.changeId(), message);
        return new AiClassificationException(message);
    }

    private static boolean causedByTimeout(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }
}
