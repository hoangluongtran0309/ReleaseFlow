package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.change.AiProvider;
import com.hoangluongtran0309.releaseflow.translation.GlossaryService;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * One term check (ADR-0049): who asked, where it stands, and what it found. {@code terms} and
 * {@code texts} are set once it succeeded, an empty list meaning it found nothing; each form names
 * the texts it was found in by ID. {@code leftOut} lists the terms the glossary already holds.
 * {@code outdated} is true when the release's translations have changed since it was asked for.
 */
public record TermCheckView(
        UUID id,
        String sourceLanguage,
        String language,
        String status,
        int textCount,
        int estimatedTokens,
        String requesterName,
        Instant requestedAt,
        Instant completedAt,
        String aiProvider,
        String aiModel,
        Long inputTokens,
        Long outputTokens,
        List<TermCheckTerm> terms,
        List<TermCheckText> texts,
        List<TermCheckLeftOutTerm> leftOut,
        String failureCode,
        Integer failureHttpStatus,
        boolean outdated
) {

    @JsonIgnore
    public boolean open() {
        return "PENDING".equals(status) || "RUNNING".equals(status);
    }

    @JsonIgnore
    public boolean succeeded() {
        return "SUCCEEDED".equals(status);
    }

    @JsonIgnore
    public boolean failed() {
        return "FAILED".equals(status);
    }

    @JsonIgnore
    public boolean usageReported() {
        return inputTokens != null && outputTokens != null;
    }

    /** The provider's own name; empty before one was asked. */
    @JsonIgnore
    public String providerLabel() {
        return Arrays.stream(AiProvider.values())
                .filter(provider -> provider.getValue().equals(aiProvider))
                .map(AiProvider::getLabel)
                .findFirst()
                .orElse("");
    }

    /**
     * Whether the glossary could hold this form as the term's fixed translation: neither is longer than
     * it takes, and its languages differ.
     */
    public boolean offers(TermCheckTerm term, TermCheckTerm.Form form) {
        return term.term().length() <= GlossaryService.MAX_TERM_LENGTH
                && form.form().length() <= GlossaryService.MAX_TERM_LENGTH
                && !Locale.forLanguageTag(sourceLanguage).getLanguage().equals(Locale.forLanguageTag(language).getLanguage());
    }

    /** The cited texts of one form, in the order they were sent. */
    public List<TermCheckText> cited(TermCheckTerm.Form form) {
        return texts.stream().filter(text -> form.texts().contains(text.id())).toList();
    }
}
