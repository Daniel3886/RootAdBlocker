package com.android.dnssinkhole.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;

@DataJpaTest
class DomainRuleRepositoryTest {

    @Autowired
    private DomainRuleRepository domainRuleRepository;

    @Test
    void findByDomainReturnsMatch() {
        domainRuleRepository.save(new DomainRule("ads.example.com", RuleType.BLOCK));

        Optional<DomainRule> rule = domainRuleRepository.findByDomainForUpdate("ads.example.com");

        assertTrue(rule.isPresent());
        assertEquals(RuleType.BLOCK, rule.get().getType());
    }

    @Test
    void uniquenessConstraintWorks() {
        domainRuleRepository.saveAndFlush(new DomainRule("ads.example.com", RuleType.BLOCK));

        assertThrows(
                DataIntegrityViolationException.class,
                () -> domainRuleRepository.saveAndFlush(new DomainRule("ads.example.com", RuleType.BLOCK)));
    }
}
