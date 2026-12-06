package com.android.dnssinkhole.rules;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface DomainRuleRepository extends JpaRepository<DomainRule, Long> {
    Optional<DomainRule> findByDomain(String domain);
}
