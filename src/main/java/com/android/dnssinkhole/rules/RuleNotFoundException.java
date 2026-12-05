package com.android.dnssinkhole.rules;

import java.io.Serial;

class RuleNotFoundException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    RuleNotFoundException(Long id) {
        super("No rule with id " + id);
    }
}
