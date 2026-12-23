package com.hoangluongtran0309.releaseflow.translation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** What a Vietnamese answer may have left in another language (#112; ADR-0036, amended 2026-12-22). */
class ForeignWordsTest {

    private static final String GOLDEN = "golden/dbvault/1.2.0-dev/deepl/";
    private static final ForeignWords NO_GLOSSARY = new ForeignWords(List.of());

    // The workspace's 331 answers, with its glossary: "skript" is the one word listed, in the five
    // texts that hold it. Without the source's prefixes, "client", "logic", "Dockerfile", "null",
    // "view", and "rollback" would be listed too.
    @Test
    void theGoldenAnswersListOnlySkript() throws IOException {
        List<String> terms = new ArrayList<>();
        for (String line : read(GOLDEN + "glossary-en-vi.tsv").split("\n")) {
            if (!line.isBlank()) {
                terms.addAll(List.of(line.split("\t")));
            }
        }
        ForeignWords foreignWords = new ForeignWords(terms);
        ObjectMapper json = new ObjectMapper();
        Map<String, List<String>> found = new LinkedHashMap<>();
        int answers = 0;
        for (String line : read(GOLDEN + "answers.jsonl").split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode answer = json.readTree(line);
            answers++;
            List<String> words = foreignWords.find(answer.path("text").stringValue(), answer.path("translation").stringValue());
            if (!words.isEmpty()) {
                found.put(answer.path("text").stringValue(), words);
            }
        }

        assertThat(answers).isEqualTo(331);
        assertThat(found).hasSize(5).allSatisfy((text, words) -> assertThat(words).containsExactly("skript"));
    }

    @Test
    void aWordNeitherVietnameseNorInTheSourceIsListedAsWritten() {
        assertThat(NO_GLOSSARY.find("Check that automated scripts still reach the right endpoints.",
                "Hãy kiểm tra xem các skript tự động có còn nhắm đến đúng endpoint hay không. Skript cũ có thể lỗi."))
                .containsExactly("skript");
        assertThat(NO_GLOSSARY.find("Old scripts may fail.", "Skript cũ có thể lỗi.")).containsExactly("Skript");
    }

    @Test
    void codeSpansUrlsPathsFilesFlagsAndIdentifiersAreNoWords() {
        assertThat(NO_GLOSSARY.find("Set the value.", "Đặt `skript` cho retention_days trong cli.properties, "
                + "với --target-id, như https://example.com/skript/docs, dbVault và MongoDB.")).isEmpty();
    }

    @Test
    void versionsAndLettersTouchingADigitAreNoWords() {
        assertThat(NO_GLOSSARY.find("Upgrade.", "Nâng cấp lên v1.4.0 hoặc 1.4.0-rc.1, chạy V14 trên S3 và x2.")).isEmpty();
    }

    @Test
    void capitalsAreKeptAsWrittenButALowercaseAbbreviationIsAWord() {
        assertThat(NO_GLOSSARY.find("Use the tool.", "Dùng API, CLI và PRs.")).isEmpty();
        assertThat(NO_GLOSSARY.find("Use the tool.", "Dùng cli.")).containsExactly("cli");
        assertThat(NO_GLOSSARY.find("Use the dbvault cli.", "Dùng cli của dbvault.")).isEmpty();
    }

    // Only a capital after the first letter keeps a word as written: one that begins a sentence is listed.
    @Test
    void aCapitalisedWordIsListedAndAnAllCapitalAbbreviationIsNot() {
        assertThat(NO_GLOSSARY.find("Old scripts and tooling.", "Skript và Werkzeug cũ, qua API, CLI, NGINX và PRs."))
                .containsExactly("Skript", "Werkzeug");
    }

    @Test
    void aNameInTheSourcePassesAndOneDeepLBroughtInIsListed() {
        assertThat(NO_GLOSSARY.find("Images are built with Docker.", "Các image được xây dựng bằng Docker.")).isEmpty();
        assertThat(NO_GLOSSARY.find("Images are built with Docker.", "Các image được triển khai lên Kubernetes."))
                .containsExactly("Kubernetes");
    }

    // Vietnamese does not inflect: DeepL writes the word a source word begins with.
    @Test
    void aWordASourceWordBeginsWithIsInTheSource() {
        assertThat(NO_GLOSSARY.find("Old clients use logical backups.", "Các client cũ dùng sao lưu logic.")).isEmpty();
    }

    // dbvault's false hit: "proxy" for "proxies". A consonant and "y" is in the source as its "ies" form.
    @Test
    void aWordEndingInAConsonantAndYIsInTheSourceAsItsIesForm() {
        assertThat(NO_GLOSSARY.find("Requests go through proxies.", "Các yêu cầu đi qua proxy.")).isEmpty();
        assertThat(NO_GLOSSARY.find("Proxies retry.", "Proxy thử lại.")).isEmpty();
        assertThat(NO_GLOSSARY.find("Requests go through PROXIES.", "Các yêu cầu đi qua proxy.")).isEmpty();
        assertThat(NO_GLOSSARY.find("Two replies.", "Hai reply.")).isEmpty();
        // Only the "ies" form of a consonant and "y", and only when the source has it.
        assertThat(NO_GLOSSARY.find("Requests go through servers.", "Các yêu cầu đi qua proxy.")).containsExactly("proxy");
        assertThat(NO_GLOSSARY.find("Two relaies.", "Hai relay.")).containsExactly("relay");
    }

    @Test
    void glossaryTermsPass() {
        ForeignWords withGlossary = new ForeignWords(List.of("artifact", "artifact", "backup target", "đích sao lưu"));
        assertThat(withGlossary.find("Store it.", "Lưu artifact vào đích sao lưu.")).isEmpty();
        assertThat(NO_GLOSSARY.find("Store it.", "Lưu artifact.")).containsExactly("artifact");
    }

    @ParameterizedTest
    @ValueSource(strings = {"trong", "khi", "nghiêng", "giữ", "quyết", "thuyền", "đường", "người", "Việt", "hoà",
            "hòa", "thuỷ", "thủy", "khoẻ", "khỏe"})
    void vietnameseWordsAreSyllablesComposedOrNot(String word) {
        String decomposed = Normalizer.normalize(word, Normalizer.Form.NFD);
        assertThat(ForeignWords.vietnamese(word)).isTrue();
        assertThat(ForeignWords.vietnamese(decomposed)).isTrue();
        assertThat(NO_GLOSSARY.find("Done.", "Đã " + word + ".")).isEmpty();
        assertThat(NO_GLOSSARY.find("Done.", "Đã " + decomposed + ".")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"skript", "client", "Dockerfile", "café", "über", "jobs", "world", "strasse"})
    void otherWordsAreNoSyllables(String word) {
        assertThat(ForeignWords.vietnamese(word)).isFalse();
        assertThat(ForeignWords.vietnamese(Normalizer.normalize(word, Normalizer.Form.NFD))).isFalse();
    }

    // The check prefers silence to noise: an English word spelled as a syllable is not listed.
    @Test
    void anEnglishWordSpelledAsASyllableIsMissedAndASingleLetterIsSkipped() {
        assertThat(NO_GLOSSARY.find("Done.", "Đã can x to hot.")).isEmpty();
    }

    @Test
    void aDecomposedWordIsJudgedAsComposedAndListedAsWritten() {
        String decomposed = Normalizer.normalize("café", Normalizer.Form.NFD);
        assertThat(NO_GLOSSARY.find("Done.", "Đã " + decomposed + ".")).containsExactly(decomposed);
        assertThat(NO_GLOSSARY.find("Done.", "Đã café và " + decomposed + ".")).containsExactly("café");
    }

    @Test
    void onlyVietnameseIsChecked() {
        assertThat(ForeignWords.checks("vi")).isTrue();
        assertThat(ForeignWords.checks("vi-VN")).isTrue();
        assertThat(ForeignWords.checks("de")).isFalse();
        assertThat(ForeignWords.checks("ja")).isFalse();
        assertThat(ForeignWords.checks("en")).isFalse();
    }

    @Test
    void aBlankAnswerListsNothing() {
        assertThat(NO_GLOSSARY.find("Done.", "")).isEmpty();
        assertThat(NO_GLOSSARY.find("Done.", null)).isEmpty();
    }

    private static String read(String resource) throws IOException {
        try (InputStream in = ForeignWordsTest.class.getClassLoader().getResourceAsStream(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
