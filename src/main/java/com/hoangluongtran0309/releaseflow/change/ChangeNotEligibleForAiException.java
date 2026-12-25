package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.configuration.LocalizedException;

public class ChangeNotEligibleForAiException extends LocalizedException {

    public ChangeNotEligibleForAiException() {
        super("error.change_not_eligible_for_ai");
    }

    private ChangeNotEligibleForAiException(String messageKey) {
        super(messageKey);
    }

    /** The AI already answered that it has too little to summarize the change. */
    static ChangeNotEligibleForAiException withoutSummary() {
        return new ChangeNotEligibleForAiException("error.change_not_eligible_for_ai.withoutSummary");
    }
}
