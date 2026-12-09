package com.android.dnssinkhole.rules;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "domain_rules")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class DomainRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String domain;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RuleType type;

    @Version
    @JsonIgnore
    private Long version;

    DomainRule(String domain, RuleType type) {
        this.domain = Objects.requireNonNull(domain, "domain");
        this.type = Objects.requireNonNull(type, "type");
    }

    void changeTypeTo(RuleType newType) {
        this.type = Objects.requireNonNull(newType, "type");
    }
}
