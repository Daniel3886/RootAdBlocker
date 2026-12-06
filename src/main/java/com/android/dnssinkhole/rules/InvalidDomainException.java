package com.android.dnssinkhole.rules;

import java.io.Serial;

class InvalidDomainException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    InvalidDomainException(String domain) {
        super("Not a valid domain name: " + domain);
    }
}
