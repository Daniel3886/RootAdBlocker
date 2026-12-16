package com.android.dnssinkhole.blocklist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import com.android.dnssinkhole.config.TestProperties;
import com.android.dnssinkhole.rules.DomainRuleDeletedEvent;
import com.android.dnssinkhole.rules.DomainRuleSavedEvent;
import com.android.dnssinkhole.rules.DomainRuleService;
import com.android.dnssinkhole.rules.RuleType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BlocklistServiceTest {

    @Mock
    private DomainRuleService domainRuleService;

    @TempDir
    private Path blocklistDir;

    private BlocklistService blocklistService;

    @BeforeEach
    void setUp() throws IOException {
        Files.writeString(blocklistDir.resolve("ads.txt"), """
                # Test blocklist
                127.0.0.1 localhost
                0.0.0.0 0.0.0.0
                0.0.0.0 googlesyndication.com
                0.0.0.0 ads.example.com # inline comment
                """);
        Files.writeString(blocklistDir.resolve("trackers.txt"), """
                0.0.0.0 doubleclick.net
                0.0.0.0 44chan.me
                """);

        blocklistService =
                new BlocklistService(domainRuleService, TestProperties.withBlocklistDir(blocklistDir.toString()));
    }

    private void initWithRules(Map<String, RuleType> rules) {
        when(domainRuleService.currentRules()).thenReturn(rules);
        blocklistService.init();
    }

    @Test
    void staticListContainsBlockedDomains() {
        initWithRules(Map.of());
        assertTrue(blocklistService.isBlocked("googlesyndication.com"));
        assertTrue(blocklistService.isBlocked("doubleclick.net"));
        assertTrue(blocklistService.isBlocked("44chan.me"));
    }

    @Test
    void loadsDomainsFromAllFilesInDirectory() {
        initWithRules(Map.of());
        assertTrue(blocklistService.isBlocked("ads.example.com"));
        assertEquals(4, blocklistService.staticListSize());
    }

    @Test
    void staticListDoesNotContainAllowedDomains() {
        initWithRules(Map.of());
        assertFalse(blocklistService.isBlocked("localhost"));
        assertFalse(blocklistService.isBlocked("0.0.0.0"));
        assertFalse(blocklistService.isBlocked("google.com"));
    }

    @Test
    void doesCaseInsensitiveMatching() {
        initWithRules(Map.of());
        assertFalse(blocklistService.isBlocked("Google.com"));
        assertTrue(blocklistService.isBlocked("44CHAN.me"));
    }

    @Test
    void doesTrailingDotMatching() {
        initWithRules(Map.of());
        assertTrue(blocklistService.isBlocked("googlesyndication.com."));
        assertTrue(blocklistService.isBlocked("doubleclick.net."));
        assertTrue(blocklistService.isBlocked("44chan.me."));
    }

    @Test
    void doesDBOverrideBlocking() {
        initWithRules(Map.of("google.com", RuleType.BLOCK));
        assertTrue(blocklistService.isBlocked("google.com"));
    }

    @Test
    void doesDBOverrideAllowing() {
        initWithRules(Map.of("doubleclick.net", RuleType.ALLOW));
        assertFalse(blocklistService.isBlocked("doubleclick.net"));
    }

    @Test
    void appliesAndRemovesRulesWithoutReload() {
        initWithRules(Map.of());

        when(domainRuleService.currentType("doubleclick.net")).thenReturn(Optional.of(RuleType.ALLOW));
        blocklistService.onRuleSaved(new DomainRuleSavedEvent("doubleclick.net"));
        assertFalse(blocklistService.isBlocked("doubleclick.net"));

        when(domainRuleService.currentType("doubleclick.net")).thenReturn(Optional.empty());
        blocklistService.onRuleDeleted(new DomainRuleDeletedEvent("doubleclick.net"));
        assertTrue(blocklistService.isBlocked("doubleclick.net"));
    }

    @Test
    void eachEventAppliesTheRuleAsCommittedWhenTheListenerRuns() {
        initWithRules(Map.of());
        // Request A blocked the domain, then request B allowed it. Whichever listener runs, it
        // reads the row as it is at that moment, so the cache ends on B's ALLOW.
        when(domainRuleService.currentType("google.com"))
                .thenReturn(Optional.of(RuleType.BLOCK))
                .thenReturn(Optional.of(RuleType.ALLOW));

        blocklistService.onRuleSaved(new DomainRuleSavedEvent("google.com"));
        assertTrue(blocklistService.isBlocked("google.com"));

        blocklistService.onRuleSaved(new DomainRuleSavedEvent("google.com"));
        assertFalse(blocklistService.isBlocked("google.com"));
    }

    @Test
    void lateSaveEventAfterDeleteDoesNotResurrectRule() {
        initWithRules(Map.of());
        when(domainRuleService.currentType("doubleclick.net")).thenReturn(Optional.empty());

        blocklistService.onRuleSaved(new DomainRuleSavedEvent("doubleclick.net"));

        assertTrue(blocklistService.isBlocked("doubleclick.net"), "falls back to the static list");
    }

    @Test
    void reloadPicksUpNewFiles() throws IOException {
        initWithRules(Map.of());
        Files.writeString(blocklistDir.resolve("extra.txt"), "0.0.0.0 tracker.example.org\n");

        assertEquals(5, blocklistService.reloadStaticList());
        assertTrue(blocklistService.isBlocked("tracker.example.org"));
    }

    @Test
    void usesTheBuiltInListWhenTheFolderIsMissing() {
        blocklistService = new BlocklistService(
                domainRuleService,
                TestProperties.withBlocklistDir(blocklistDir.resolve("missing").toString()));
        initWithRules(Map.of());

        assertTrue(blocklistService.isBlocked("googleadservices.com"));
        assertEquals(4, blocklistService.staticListSize());
    }

    @Test
    void usesTheBuiltInListWhenTheFolderHasNoDomains() throws IOException {
        Path emptyDir = Files.createDirectory(blocklistDir.resolve("empty"));
        Files.writeString(emptyDir.resolve("failed-download.txt"), "");
        blocklistService =
                new BlocklistService(domainRuleService, TestProperties.withBlocklistDir(emptyDir.toString()));
        initWithRules(Map.of());

        assertEquals(4, blocklistService.staticListSize());
    }

    @Test
    void aFolderWithDomainsReplacesTheBuiltInList() {
        initWithRules(Map.of());
        assertFalse(blocklistService.isBlocked("googleadservices.com"));
    }
}
