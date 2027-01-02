package com.hoangluongtran0309.releaseflow.release;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What is kept of an AI's answer to a term check (ADR-0049, amended 2027-01-01): a wrong citation
 * costs itself and not its term, words have edges where their script has them, forms are one by
 * their letters, and words are stored as the texts write them.
 */
class TermCheckAnswerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<TermCheckText> CLIENT = texts(
            "The client checks the store.", "Máy khách kiểm tra kho.",
            "Clients retry a lost call.", "Khách hàng gọi lại khi mất kết nối.",
            "A client keeps its key.", "Client giữ khóa của nó.");

    @Test
    void keepsATermAndItsFormsWithTheTextsTheyWereFoundIn() {
        TermCheckAnswer.Result result = read(CLIENT, term("client",
                form("máy khách", "t1"), form("khách hàng", "t2"), form("client", "t3")));

        assertThat(result.leftOut()).isEmpty();
        assertThat(result.findings().texts()).isEqualTo(CLIENT);
        assertThat(result.findings().terms()).containsExactly(new TermCheckTerm("client", List.of(
                new TermCheckTerm.Form("Máy khách", List.of("t1")),
                new TermCheckTerm.Form("Khách hàng", List.of("t2")),
                new TermCheckTerm.Form("Client", List.of("t3")))));
    }

    @Test
    void aWrongCitationCostsItselfAndNotItsTerm() {
        // An ID never sent, a form not in its text, and a text without the term.
        List<TermCheckText> texts = texts(
                "The client checks the store.", "Máy khách kiểm tra kho.",
                "Clients retry a lost call.", "Khách hàng gọi lại khi mất kết nối.",
                "The store is checked.", "Máy khách kiểm tra kho.");
        TermCheckAnswer.Result result = read(texts, term("client",
                form("máy khách", "t9", "t1", "t3"), form("khách hàng", "t1", "t2"), form("phần mềm khách", "t1", "t2")));

        assertThat(forms(result)).containsExactly("Máy khách", "Khách hàng");
        assertThat(result.findings().terms().getFirst().forms()).extracting(TermCheckTerm.Form::texts)
                .containsExactly(List.of("t1"), List.of("t2"));
        assertThat(result.findings().texts()).as("only what is still cited is kept").containsExactly(texts.get(0), texts.get(1));
    }

    @Test
    void aTermNeedsTwoFormsAcrossTwoTexts() {
        assertThat(read(CLIENT, term("client", form("máy khách", "t1"))).findings().terms()).as("one form").isEmpty();
        assertThat(read(CLIENT, term("client", form("máy khách", "t1"), form("khách", "t1"))).findings().terms())
                .as("one text").isEmpty();
        assertThat(read(CLIENT, term("client", form("máy khách", "t1"), form("khách hàng", "t1"))).findings())
                .as("nothing left").isEqualTo(new TermCheckFindings(List.of(), List.of()));
    }

    @Test
    void formsThatDifferOnlyInCaseSpaceOrPunctuationAreOne() {
        List<TermCheckText> texts = texts(
                "Dry run first.", "Chạy thử trước.",
                "A dry run is safe.", "Chạy-thử thì an toàn.",
                "The dry run ends.", "Lần CHẠY  THỬ kết thúc.");
        assertThat(read(texts, term("dry run", form("Chạy thử", "t1"), form("chạy-thử", "t2"), form("chạy thử", "t3")))
                .findings().terms()).isEmpty();

        // Their citations are joined, beside a form that does differ.
        List<TermCheckText> four = new ArrayList<>(texts);
        four.add(new TermCheckText("t4", "Use dry run.", "Dùng dry run."));
        TermCheckAnswer.Result result = read(four, term("dry run", form("Chạy thử", "t1"), form("chạy-thử", "t2"),
                form("chạy thử", "t3"), form("dry run", "t4"), form("--", "t1")));
        assertThat(result.findings().terms().getFirst().forms()).containsExactly(
                new TermCheckTerm.Form("Chạy thử", List.of("t1", "t2", "t3")),
                new TermCheckTerm.Form("dry run", List.of("t4")));
    }

    @Test
    void oneTermListedTwiceIsOneTerm() {
        TermCheckAnswer.Result result = read(CLIENT, term("client", form("máy khách", "t1")),
                term("Client", form("khách hàng", "t2")));
        assertThat(result.findings().terms()).hasSize(1);
        assertThat(forms(result)).containsExactly("Máy khách", "Khách hàng");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            port      | Export it.            | false
            port      | Reports grow.         | false
            port      | The port2 name.       | false
            port      | Open the port.        | true
            port      | Open (port) now.      | true
            API       | 새 API를 엽니다.           | true
            порт      | Экспорт готов.        | false
            порт      | Открыт порт.          | true
            --force   | Run x--force now.     | true
            客户端     | 新客户端已就绪。            | true
            """)
    void wordsHaveEdgesOnlyInTheScriptsThatSeparateThem(String term, String source, boolean found) {
        List<TermCheckText> texts = texts(source, "một", term, "hai");
        assertThat(read(texts, "fr", Map.of(), term(term, form("một", "t1"), form("hai", "t2"))).findings().terms())
                .hasSize(found ? 1 : 0);
    }

    @Test
    void aFormHasEdgesToo() {
        List<TermCheckText> texts = texts("The kho.", "Khoá kho.", "The kho again.", "Khoá.");
        // "kho" is inside "khoá", so the second text does not hold it, decomposed or composed.
        for (Normalizer.Form form : List.of(Normalizer.Form.NFC, Normalizer.Form.NFD)) {
            List<TermCheckText> written = texts.stream().map(text -> new TermCheckText(text.id(), text.source(),
                    Normalizer.normalize(text.translation(), form))).toList();
            assertThat(read(written, term("kho", form("kho", "t1", "t2"), form("khoá", "t2"))).findings().terms()
                    .getFirst().forms()).containsExactly(new TermCheckTerm.Form("kho", List.of("t1")),
                    new TermCheckTerm.Form("Khoá", List.of("t2")));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "backups, The backup ends.", "backup, The backups end.",
            "retry, Both retries fail.", "retries, One retry fails.",
            "branch, Two branches merge.", "branches, One branch merges.",
            "key, Both keys work."})
    void aSimpleEnglishPluralIsTheSameTerm(String term, String source) {
        List<TermCheckText> texts = texts(source, "một", source, "hai");
        assertThat(read(texts, term(term, form("một", "t1"), form("hai", "t2"))).findings().terms()).hasSize(1);
        assertThat(read(texts, "fr", Map.of(), term(term, form("một", "t1"), form("hai", "t2"))).findings().terms())
                .as("only when the source is English").isEmpty();
    }

    @Test
    void theTermIsStoredAsTheFirstTextThatWritesItsNumber() {
        List<TermCheckText> texts = texts("Clients retry.", "một", "The Client waits.", "hai", "A client ends.", "một");
        assertThat(read(texts, term("client", form("một", "t1", "t3"), form("hai", "t2"))).findings().terms().getFirst()
                .term()).as("a plural is stored only when no cited text has what the answer says").isEqualTo("Client");
        List<TermCheckText> plural = texts("Clients retry.", "một", "Both clients wait.", "hai");
        assertThat(read(plural, term("client", form("một", "t1"), form("hai", "t2"))).findings().terms().getFirst()
                .term()).isEqualTo("Clients");
    }

    @Test
    void wordsAreStoredOnOneLine() {
        List<TermCheckText> texts = texts("A dry\n  run.", "chạy\n  thử", "The dry run.", "dry run");
        TermCheckTerm term = read(texts, term("dry run", form("chạy thử", "t1"), form("dry run", "t2"))).findings()
                .terms().getFirst();
        assertThat(term.term()).isEqualTo("dry run");
        assertThat(term.forms().getFirst().form()).isEqualTo("chạy thử");
    }

    @Test
    void keepsNoMoreThanTheAnswerMayHold() {
        List<TermCheckText> texts = IntStream.rangeClosed(1, 12).mapToObj(number -> new TermCheckText("t" + number,
                "The word here " + String.join(" ", IntStream.rangeClosed(1, 40).mapToObj(term -> "term" + term).toList()),
                "một hai ba bốn năm")).toList();
        String[] all = texts.stream().map(TermCheckText::id).toArray(String[]::new);
        String[] terms = IntStream.rangeClosed(1, 40).mapToObj(number -> term("term" + number, form("một", all),
                form("hai", all), form("ba", all), form("bốn", all), form("năm", all))).toArray(String[]::new);

        TermCheckAnswer.Result result = read(texts, terms);

        assertThat(result.findings().terms()).hasSize(30).allSatisfy(term -> {
            assertThat(term.forms()).hasSize(4);
            assertThat(term.forms()).allSatisfy(form -> assertThat(form.texts()).hasSize(5));
        });
        assertThat(result.findings().texts()).hasSize(5);
    }

    @ParameterizedTest
    @ValueSource(strings = {"client", "Client", "clients"})
    void aTermTheGlossaryHoldsIsLeftOutAndNamed(String entry) {
        TermCheckAnswer.Result result = read(CLIENT, "en", Map.of(entry, "máy khách", "store", "kho"),
                term("client", form("máy khách", "t1"), form("khách hàng", "t2")));
        assertThat(result.findings()).isEqualTo(new TermCheckFindings(List.of(), List.of()));
        assertThat(result.leftOut()).containsExactly(new TermCheckLeftOutTerm(
                "client", entry));
    }

    @Test
    void aTermTheGlossaryDoesNotHoldWholeStays() {
        TermCheckAnswer.Result result = read(CLIENT, "en", Map.of("client key", "khóa máy khách"),
                term("client", form("máy khách", "t1"), form("khách hàng", "t2")));
        assertThat(result.leftOut()).isEmpty();
        assertThat(result.findings().terms()).hasSize(1);
    }

    @Test
    void aMalformedItemCostsItself() {
        String answer = """
                {"terms":[7,{"term":"client"},{"term":"","forms":[]},
                 {"term":"client","forms":[3,{"form":"máy khách","texts":["t1",1]},{"form":"khách hàng","texts":["t2"]}]}]}""";
        assertThat(TermCheckAnswer.read(answer, CLIENT, "en", Map.of(), JSON)).get()
                .satisfies(result -> assertThat(forms(result)).containsExactly("Máy khách", "Khách hàng"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not JSON", "[]", "{}", "{\"terms\":{}}", "{\"terms\":[", "null"})
    void anAnswerThatIsNotWhatWasAskedIsNone(String answer) {
        assertThat(TermCheckAnswer.read(answer, CLIENT, "en", Map.of(), JSON)).isEmpty();
    }

    @Test
    void anEmptyListIsAnAnswer() {
        assertThat(TermCheckAnswer.read("{\"terms\":[]}", CLIENT, "en", Map.of(), JSON)).contains(
                new TermCheckAnswer.Result(new TermCheckFindings(List.of(), List.of()), List.of()));
    }

    private static List<String> forms(TermCheckAnswer.Result result) {
        return result.findings().terms().getFirst().forms().stream().map(TermCheckTerm.Form::form).toList();
    }

    private static TermCheckAnswer.Result read(List<TermCheckText> texts, String... terms) {
        return read(texts, "en", Map.of(), terms);
    }

    private static TermCheckAnswer.Result read(List<TermCheckText> texts, String sourceLanguage,
                                               Map<String, String> glossary, String... terms) {
        return TermCheckAnswer.read("{\"terms\":[" + String.join(",", terms) + "]}", texts, sourceLanguage, glossary, JSON)
                .orElseThrow();
    }

    private static String term(String term, String... forms) {
        return "{\"term\":" + JSON.writeValueAsString(term) + ",\"forms\":[" + String.join(",", forms) + "]}";
    }

    private static String form(String form, String... texts) {
        return JSON.writeValueAsString(Map.of("form", form, "texts", List.of(texts)));
    }

    // Sources and translations in turn, numbered as they are sent.
    private static List<TermCheckText> texts(String... wordings) {
        return IntStream.range(0, wordings.length / 2)
                .mapToObj(pair -> new TermCheckText("t" + (pair + 1), wordings[2 * pair], wordings[2 * pair + 1]))
                .toList();
    }
}
