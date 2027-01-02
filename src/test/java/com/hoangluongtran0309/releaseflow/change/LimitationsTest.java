package com.hoangluongtran0309.releaseflow.change;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class LimitationsTest {

    @Test
    void keepsWhatTheChangeSaysItDoesNotDoYet() {
        assertThat(Limitations.stated("Server certificate validation is enforced only for MongoDB."))
                .isEqualTo("Server certificate validation is enforced only for MongoDB.");
        assertThat(Limitations.stated("Existing passwords keep the old scheme until each target is next saved.\n"
                + "- The CLI stays in English."))
                .isEqualTo("Existing passwords keep the old scheme until each target is next saved.\n- The CLI stays in English.");
    }

    // Remarks the AI wrote about its input in the dbvault replays, and their kind.
    @ParameterizedTest
    @ValueSource(strings = {
            "Specific method names, APIs, or configuration parameters are not detailed.",
            "Rollback steps are not provided.",
            "The exact version is not specified in the pull request.",
            "No information about performance impact is given.",
            "The pull request does not mention which databases are affected.",
            "Whether existing schedules migrate is unclear.",
            "No details on error handling.",
            "No detail about the retry policy.",
            "No mention of multi-user support or role-based access.",
            "The change makes no mention of Windows.",
            "It does not mention whether existing schedules migrate.",
            "Support for other databases is not mentioned.",
            "Không đề cập đến hỗ trợ nhiều người dùng.",
            "Phạm vi ảnh hưởng không được nêu rõ.",
            "Không có thông tin về cách rollback."
    })
    void dropsASentenceAboutTheInputItself(String remark) {
        assertThat(Limitations.stated(remark)).isEmpty();
        assertThat(Limitations.stated("Only MongoDB validates certificates yet. " + remark))
                .isEqualTo("Only MongoDB validates certificates yet.");
        assertThat(Limitations.stated("- " + remark + "\n- Only MongoDB validates certificates yet."))
                .isEqualTo("- Only MongoDB validates certificates yet.");
    }

    // Sentences the AI wrote in the dbvault replays that only say what the change touches.
    @ParameterizedTest
    @ValueSource(strings = {
            "The change does not affect default (text) output; only the newly specified json format is altered.",
            "No changes to production code or user-facing features; the improvements apply only to test coverage.",
            "No code functionality or user experience is affected; updates and alerts only help with project maintenance.",
            "Only the integration test infrastructure is changed; no production configuration or storage profile is affected.",
            "Only the compression process has changed; other backup logic remains as before.",
            "No specific changes to dbvault code were made; only the parent dependency version was updated.",
            "This has no impact on existing backups.",
            "It only affects the CI environment.",
            "The next-run info and the misfire rule are unchanged.",
            "No other user-facing features are mentioned as changed.",
            "Thay đổi này không ảnh hưởng đến API HTTP."
    })
    void dropsASentenceThatOnlyStatesTheScope(String scope) {
        assertThat(Limitations.stated(scope)).isEmpty();
        assertThat(Limitations.stated("Only MongoDB validates certificates yet. " + scope))
                .isEqualTo("Only MongoDB validates certificates yet.");
        assertThat(Limitations.stated("- " + scope + "\n- Only MongoDB validates certificates yet."))
                .isEqualTo("- Only MongoDB validates certificates yet.");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Certificate validation is enforced only for MongoDB.",
            "Localization applies only to the web console; HTTP API, CLI, logs, and notifications remain English-only.",
            "Restore only applies the backup's dump; tables not present in the backup are left unchanged.",
            "Restores still do not reset the schema; tables not present in the backup remain unchanged.",
            "Storage profile secrets are not included in this change.",
            "Error messages are not output as JSON and remain on stderr."
    })
    void keepsALimitationThatMentionsWhereItApplies(String limitation) {
        assertThat(Limitations.stated(limitation)).isEqualTo(limitation);
    }

    // Remarks that no step is given, from the round of gpt-6-luna and the recordings of gpt-4.1 (#113).
    @ParameterizedTest
    @ValueSource(strings = {
            "No migration step is specified.",
            "No migration steps are specified.",
            "No customer action is described.",
            "No customer action is specified.",
            "No action is described.",
            "No customer step is specified.",
            "No deployment or configuration step is specified.",
            "No operational changes or migration steps are mentioned.",
            "No change to the service or a customer migration step is described.",
            "No migration step is described in this change.",
            "No rollback step is given for operators.",
            "The change does not specify a customer setup step.",
            "The change describes no required customer step.",
            "The issue does not specify an operational step.",
            "This change describes console behavior; it does not describe a deployment or configuration change.",
            "No migration step is specified; no customer action is described.",
            "Không có bước chuyển đổi nào được nêu.",
            "Không có hành động nào được mô tả cho khách hàng.",
            "Không nêu bước chuyển đổi nào.",
            "Thay đổi này không chỉ định bước thiết lập nào cho khách hàng.",
            "Các bước chuyển đổi chưa được chỉ định.",
            "Thay đổi này mô tả hành vi của bảng điều khiển; nó không mô tả thay đổi triển khai hoặc cấu hình."
    })
    void dropsARemarkThatNoStepIsGiven(String remark) {
        assertThat(Limitations.withoutRemarksOnTheInput(remark)).isEmpty();
        assertThat(Limitations.stated(remark)).isEmpty();
        assertThat(Limitations.isRemarkOnTheInput(remark)).isTrue();
        assertThat(Limitations.withoutRemarksOnTheInput("Backups are encrypted. " + remark + " Old ones stay."))
                .isEqualTo("Backups are encrypted. Old ones stay.");
        assertThat(Limitations.withoutRemarksOnTheInput("- " + remark + "\n- Backups are encrypted."))
                .isEqualTo("- Backups are encrypted.");
        assertThat(Limitations.withoutRemarksOnTheInput("- " + remark + " Backups are encrypted."))
                .isEqualTo("- Backups are encrypted.");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Deleting old artifacts is logged, and no migration step is specified."
                    + "| Deleting old artifacts is logged.",
            "The reported skip in spring and duplicate run in autumn are addressed; the issue does not specify an operational step."
                    + "| The reported skip in spring and duplicate run in autumn are addressed.",
            "Existing schedules move to the new zone, but rollback steps are not provided."
                    + "| Existing schedules move to the new zone.",
            "No migration step is specified, and the old format stays readable."
                    + "| The old format stays readable.",
            "Old keys stay; no migration step is specified; new keys are longer."
                    + "| Old keys stay; new keys are longer.",
            "No customer action is described; `dbvault-cli` reads both files."
                    + "| `dbvault-cli` reads both files.",
            "Việc xóa các tệp cũ được ghi lại, và không có bước chuyển đổi nào được nêu."
                    + "| Việc xóa các tệp cũ được ghi lại.",
            "Không có bước chuyển đổi nào được nêu; định dạng cũ vẫn đọc được."
                    + "| Định dạng cũ vẫn đọc được."
    })
    void leavesOutOnlyTheClauseThatSaysNoStepIsGiven(String sentence, String rest) {
        assertThat(Limitations.withoutRemarksOnTheInput(sentence)).isEqualTo(rest);
        assertThat(Limitations.withoutRemarksOnTheInput("1. " + sentence)).isEqualTo("1. " + rest);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "It makes no changes to backups.",
            "Without a limit, the response is unchanged.",
            "If no backups would be deleted, the command says so in one line.",
            "Deployments without the operator account configured need to set its environment values.",
            "If no action is specified, the command lists the backups.",
            "The command stops when no action is specified.",
            "No migration step is required.",
            "No configuration changes are listed on the page.",
            "No backup is described as complete until its checksum matches.",
            "Truncated archives are detected early, but no additional recovery steps are provided.",
            "No migration step is specified; dbvault reads both files.",
            "Không cần thao tác nào.",
            "Nếu không có bản sao lưu nào bị xóa, lệnh sẽ nói rõ trong một dòng.",
            "Bản sao lưu không thay đổi."
    })
    void keepsWhatIsNoRemarkThatNoStepIsGiven(String sentence) {
        assertThat(Limitations.withoutRemarksOnTheInput(sentence)).isEqualTo(sentence);
        assertThat(Limitations.isRemarkOnTheInput(sentence)).isFalse();
    }

    @Test
    void aLongAnswerIsReadQuickly() {
        String repeated = "No " + "migration or rollback, ".repeat(2_000) + "step";
        assertThat(assertTimeoutPreemptively(Duration.ofSeconds(2), () -> Limitations.withoutRemarksOnTheInput(repeated)))
                .isEqualTo(repeated);
    }

    @Test
    void nothingStaysNothing() {
        assertThat(Limitations.stated("")).isEmpty();
    }
}
