package com.hoangluongtran0309.releaseflow.release;

import java.util.List;

/**
 * A source term the translations render in more than one way, and each form with the IDs of the
 * texts it was found in. Both are written as the first cited text writes them (ADR-0049).
 */
public record TermCheckTerm(String term, List<Form> forms) {

    public record Form(String form, List<String> texts) {
    }
}
