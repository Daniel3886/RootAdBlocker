package com.android.dnssinkhole.rules;

public record DomainRuleSavedEvent(String domain, RuleType type) {}
