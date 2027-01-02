package com.hoangluongtran0309.releaseflow.release;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** An ask for a term check: the language, and the estimate the person read (ADR-0049). */
public class TermCheckRequest {

    @NotBlank(message = "{validation.termCheck.language}")
    private String language;

    @NotNull(message = "{validation.termCheck.estimatedTokens}")
    @Positive(message = "{validation.termCheck.estimatedTokens}")
    private Integer estimatedTokens;

    public String getLanguage() {
        return language;
    }

    public void setLanguage(String language) {
        this.language = language;
    }

    public Integer getEstimatedTokens() {
        return estimatedTokens;
    }

    public void setEstimatedTokens(Integer estimatedTokens) {
        this.estimatedTokens = estimatedTokens;
    }
}
