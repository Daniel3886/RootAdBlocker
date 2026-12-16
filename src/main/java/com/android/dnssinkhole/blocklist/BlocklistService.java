package com.android.dnssinkhole.blocklist;

import com.android.dnssinkhole.common.DomainNames;
import com.android.dnssinkhole.config.SinkholeProperties;
import com.android.dnssinkhole.rules.DomainRuleDeletedEvent;
import com.android.dnssinkhole.rules.DomainRuleSavedEvent;
import com.android.dnssinkhole.rules.DomainRuleService;
import com.android.dnssinkhole.rules.RuleType;
import jakarta.annotation.PostConstruct;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Service
public class BlocklistService {

    private static final String BUILT_IN_LIST = "/blocklist/default-hosts.txt";

    private final DomainRuleService domainRuleService;
    private final Path blocklistPath;
    private final Map<String, RuleType> overrides = new ConcurrentHashMap<>();
    private volatile Set<String> staticBlockedDomains = Set.of();

    BlocklistService(DomainRuleService domainRuleService, SinkholeProperties properties) {
        this.domainRuleService = domainRuleService;
        this.blocklistPath = Path.of(properties.blocklist().dir());
    }

    @PostConstruct
    void init() {
        reloadStaticList();
        reloadOverrides();
    }

    synchronized int reloadStaticList() {
        Path path = blocklistPath.toAbsolutePath();
        Set<String> domains = new HashSet<>();
        String source = path.toString();
        try {
            if (Files.isDirectory(path)) {
                loadDirectory(path, domains);
            } else if (Files.isRegularFile(path)) {
                loadFile(path, domains);
            }
            if (domains.isEmpty()) {
                log.warn(
                        "No domains found at {}. Using the built-in sample list, which blocks only a few"
                                + " domains. Download a full list there for real blocking.",
                        path);
                source = "the built-in sample list";
                loadBuiltInList(domains);
            }
        } catch (IOException e) {
            log.error("Failed to read blocklist from {}. Keeping the previous list.", source, e);
            return staticBlockedDomains.size();
        }

        staticBlockedDomains = Collections.unmodifiableSet(domains);
        log.info("Loaded {} domains into the static blocklist from {}", domains.size(), source);
        return domains.size();
    }

    synchronized void reloadOverrides() {
        Map<String, RuleType> fresh = domainRuleService.currentRules();
        overrides.keySet().retainAll(fresh.keySet());
        overrides.putAll(fresh);
        log.info("Loaded {} block/allow rules from the database", fresh.size());
    }

    @TransactionalEventListener
    void onRuleSaved(DomainRuleSavedEvent event) {
        refreshOverride(event.domain());
    }

    @TransactionalEventListener
    void onRuleDeleted(DomainRuleDeletedEvent event) {
        refreshOverride(event.domain());
    }

    // Each listener runs after its own commit, but two of them can run in either order. Copying
    // the event would let an older change land last. Re-reading the row under the lock means the
    // last listener to run always writes the newest committed state.
    private synchronized void refreshOverride(String domain) {
        domainRuleService
                .currentType(domain)
                .ifPresentOrElse(type -> overrides.put(domain, type), () -> overrides.remove(domain));
    }

    public boolean isBlocked(String domain) {
        String normalized = DomainNames.normalize(domain);
        RuleType override = overrides.get(normalized);
        if (override != null) {
            return override == RuleType.BLOCK;
        }
        return staticBlockedDomains.contains(normalized);
    }

    public int staticListSize() {
        return staticBlockedDomains.size();
    }

    private void loadDirectory(Path directory, Set<String> domains) throws IOException {
        try (Stream<Path> files = Files.walk(directory)) {
            Iterator<Path> iterator = files.filter(Files::isRegularFile).iterator();
            while (iterator.hasNext()) {
                loadFile(iterator.next(), domains);
            }
        }
    }

    private void loadFile(Path file, Set<String> domains) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            loadLines(reader, domains);
        }
    }

    private void loadBuiltInList(Set<String> domains) throws IOException {
        InputStream in = BlocklistService.class.getResourceAsStream(BUILT_IN_LIST);
        if (in == null) {
            throw new IOException(BUILT_IN_LIST + " is missing from the jar");
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            loadLines(reader, domains);
        }
    }

    private void loadLines(BufferedReader reader, Set<String> domains) throws IOException {
        String line;
        while ((line = reader.readLine()) != null) {
            parseHostsLine(line, domains);
        }
    }

    private void parseHostsLine(String line, Set<String> domains) {
        int commentStart = line.indexOf('#');
        String content = (commentStart >= 0 ? line.substring(0, commentStart) : line).trim();
        if (content.isEmpty()) {
            return;
        }

        String[] parts = content.split("\\s+");
        for (int i = 1; i < parts.length; i++) {
            String domain = DomainNames.normalize(parts[i]);
            if (!isLocalName(domain)) {
                domains.add(domain);
            }
        }
    }

    private static boolean isLocalName(String domain) {
        return domain.equals("localhost")
                || domain.equals("localhost.localdomain")
                || domain.equals("local")
                || domain.equals("broadcasthost")
                || domain.equals("0.0.0.0")
                || domain.startsWith("ip6-");
    }
}
