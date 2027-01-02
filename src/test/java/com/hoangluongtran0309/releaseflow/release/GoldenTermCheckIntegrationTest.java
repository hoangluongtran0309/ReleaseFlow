package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.change.AiAnswer;
import com.hoangluongtran0309.releaseflow.change.AiRequest;
import com.hoangluongtran0309.releaseflow.change.AiUsage;
import com.hoangluongtran0309.releaseflow.change.ConfiguredAi;
import com.hoangluongtran0309.releaseflow.support.OpenAiStub;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two answers gpt-6-luna really gave to the term check (#112, ADR-0049), for the Vietnamese notes of
 * dbvault's v1.4.0 and v0.2.0. Each request is built again from the texts it held, and its body must
 * equal the one that was sent, byte for byte; the recorded answer, read with the glossary of that
 * day, must give the result ReleaseFlow gave then.
 *
 * <p>The package in {@code golden/dbvault/1.6.0-dev-term-check/} comes from the workspace and is
 * never edited here; see {@code golden/dbvault/README.md}. It holds the texts that were sent, not the
 * releases they came from, so how the texts are chosen is {@code TermCheckIntegrationTest}'s.
 */
class GoldenTermCheckIntegrationTest extends PostgreSqlIntegrationTest {

    private static final String PACKAGE = "golden/dbvault/1.6.0-dev-term-check/";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final OpenAiStub OPENAI = OpenAiStub.start();

    @Autowired
    private ConfiguredAi ai;

    @Autowired
    private ObjectMapper objectMapper;

    // As the recording ran: the model takes no temperature but its own.
    @DynamicPropertySource
    static void provider(DynamicPropertyRegistry registry) {
        registry.add("releaseflow.ai.provider", () -> "openai");
        registry.add("releaseflow.ai.temperature", () -> "default");
        registry.add("releaseflow.openai.base-url", OPENAI::baseUrl);
        registry.add("releaseflow.openai.api-key", () -> "sk-golden-test");
        registry.add("releaseflow.openai.model", () -> "gpt-6-luna");
    }

    @AfterAll
    static void stopProvider() {
        OPENAI.close();
    }

    @BeforeEach
    void resetProvider() {
        OPENAI.reset();
    }

    @Test
    void thePackageIsAsTheWorkspaceWroteIt() throws Exception {
        List<String> manifest = text("MANIFEST.sha256").lines().toList();
        assertThat(manifest).hasSize(8);
        for (String line : manifest) {
            String file = line.substring(64).strip();
            assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes(file))))
                    .as(file + " matches MANIFEST.sha256").isEqualTo(line.substring(0, 64));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"v1.4.0", "v0.2.0"})
    void theRequestIsTheOneThatWasSentAndItsAnswerGivesTheSameResult(String release) throws Exception {
        JsonNode recorded = JSON.readTree(text(release + "/result.json"));
        Sent sent = sent(release);
        AiRequest request = TermCheckPrompt.request(sent.sourceLanguage(), sent.targetLanguage(), sent.texts(), objectMapper);
        OPENAI.respond(200, text(release + "/answer.json"));

        AiAnswer answer = ai.ask(request, Duration.ofSeconds(30));

        assertThat(OPENAI.requests()).hasSize(1);
        assertThat(OPENAI.requests().getFirst().body()).isEqualTo(text(release + "/request.json"));
        assertThat(sent.texts()).hasSize(recorded.path("textCount").intValue());
        assertThat(TermCheckPrompt.estimatedTokens(request)).isEqualTo(recorded.path("estimatedTokens").intValue());
        assertThat(answer.usage()).isEqualTo(new AiUsage(recorded.path("inputTokens").longValue(),
                recorded.path("outputTokens").longValue()));
        TermCheckAnswer.Result result = read(answer, sent, glossary());
        assertSame(result.findings().terms(), recorded.path("terms"));
        assertSame(result.findings().texts(), recorded.path("texts"));
        assertSame(result.leftOut(), recorded.path("leftOut"));
    }

    // The entry dbvault added after v1.4.0 settles the term, and nothing else of the result moves.
    @Test
    void aTermTheGlossaryHoldsByNowIsSetAsideInstead() throws Exception {
        Sent sent = sent("v1.4.0");
        OPENAI.respond(200, text("v1.4.0/answer.json"));
        AiAnswer answer = ai.ask(TermCheckPrompt.request(sent.sourceLanguage(), sent.targetLanguage(), sent.texts(),
                objectMapper), Duration.ofSeconds(30));
        TermCheckAnswer.Result before = read(answer, sent, glossary());
        Map<String, String> glossary = glossary();
        assertThat(glossary.put("client", "máy khách")).isNull();

        TermCheckAnswer.Result after = read(answer, sent, glossary);

        assertThat(before.findings().terms()).extracting(TermCheckTerm::term).contains("client");
        assertThat(after.leftOut()).contains(new TermCheckLeftOutTerm("client", "client"))
                .containsAll(before.leftOut()).hasSize(before.leftOut().size() + 1);
        assertThat(after.findings().terms()).isEqualTo(before.findings().terms().stream()
                .filter(term -> !term.term().equals("client")).toList());
    }

    private TermCheckAnswer.Result read(AiAnswer answer, Sent sent, Map<String, String> glossary) {
        return TermCheckAnswer.read(answer.content(), sent.texts(), sent.sourceLanguage(), glossary, objectMapper)
                .orElseThrow();
    }

    private void assertSame(Object actual, JsonNode recorded) {
        assertThat(JSON.readTree(objectMapper.writeValueAsString(actual))).isEqualTo(recorded);
    }

    private record Sent(String sourceLanguage, String targetLanguage, List<TermCheckText> texts) {
    }

    private static Sent sent(String release) throws IOException {
        JsonNode message = JSON.readTree(JSON.readTree(text(release + "/request.json")).path("messages").get(1)
                .path("content").stringValue());
        List<TermCheckText> texts = new ArrayList<>();
        message.path("texts").forEach(text -> texts.add(new TermCheckText(text.path("id").stringValue(),
                text.path("source").stringValue(), text.path("translation").stringValue())));
        return new Sent(message.path("source_language").stringValue(), message.path("target_language").stringValue(), texts);
    }

    private static Map<String, String> glossary() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        text("glossary-en-vi.tsv").lines().map(line -> line.split("\t", -1)).forEach(entry -> entries.put(entry[0], entry[1]));
        assertThat(entries).hasSize(54);
        return entries;
    }

    private static String text(String file) throws IOException {
        return new String(bytes(file), StandardCharsets.UTF_8);
    }

    private static byte[] bytes(String file) throws IOException {
        try (InputStream input = GoldenTermCheckIntegrationTest.class.getClassLoader().getResourceAsStream(PACKAGE + file)) {
            assertThat(input).as(PACKAGE + file).isNotNull();
            return input.readAllBytes();
        }
    }
}
