package com.android.dnssinkhole.rules;

import com.android.dnssinkhole.common.DomainNames;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DomainRuleService {

    private final DomainRuleRepository domainRuleRepository;
    private final ApplicationEventPublisher events;

    DomainRuleService(DomainRuleRepository domainRuleRepository, ApplicationEventPublisher events) {
        this.domainRuleRepository = domainRuleRepository;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public Map<String, RuleType> currentRules() {
        return domainRuleRepository.findAll().stream()
                .collect(Collectors.toMap(DomainRule::getDomain, DomainRule::getType));
    }

    // Called from after-commit listeners. REQUIRES_NEW gives the read its own transaction instead of
    // joining the one that has just committed.
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<RuleType> currentType(String domain) {
        return domainRuleRepository.findTypeByDomain(domain);
    }

    @Transactional(readOnly = true)
    List<DomainRule> findAll() {
        return domainRuleRepository.findAll();
    }

    @Transactional
    DomainRule blockDomain(String rawDomain) {
        return saveRule(rawDomain, RuleType.BLOCK);
    }

    @Transactional
    DomainRule allowDomain(String rawDomain) {
        return saveRule(rawDomain, RuleType.ALLOW);
    }

    @Transactional
    void delete(Long id) {
        DomainRule rule = domainRuleRepository.findById(id).orElseThrow(() -> new RuleNotFoundException(id));
        domainRuleRepository.delete(rule);
        events.publishEvent(new DomainRuleDeletedEvent(rule.getDomain()));
    }

    private DomainRule saveRule(String rawDomain, RuleType type) {
        String domain = normalizeAndValidate(rawDomain);

        DomainRule rule = domainRuleRepository
                .findByDomainForUpdate(domain)
                .map(existing -> {
                    existing.changeTypeTo(type);
                    return existing;
                })
                .orElseGet(() -> new DomainRule(domain, type));

        DomainRule saved = domainRuleRepository.save(rule);
        events.publishEvent(new DomainRuleSavedEvent(saved.getDomain()));
        return saved;
    }

    private static String normalizeAndValidate(String rawDomain) {
        String domain = DomainNames.normalize(rawDomain);
        if (!DomainNames.isValid(domain)) {
            throw new InvalidDomainException(rawDomain);
        }
        return domain;
    }
}
