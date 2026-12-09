package com.android.dnssinkhole.rules;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface DomainRuleRepository extends JpaRepository<DomainRule, Long> {
    @Lock(LockModeType.OPTIMISTIC_FORCE_INCREMENT)
    @Query("select r from DomainRule r where r.domain = :domain")
    Optional<DomainRule> findByDomainForUpdate(String domain);

    @Query("select r.type from DomainRule r where r.domain = :domain")
    Optional<RuleType> findTypeByDomain(String domain);
}
