package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.configuration.LocalizedException;

public class TranslationsNotReadyException extends LocalizedException {

    public TranslationsNotReadyException() {
        this("error.translations_not_ready");
    }

    TranslationsNotReadyException(String messageKey) {
        super(messageKey);
    }
}
