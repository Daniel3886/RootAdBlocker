# RootAdBlocker (Spring Boot, running on a rooted Android device via Termux)

## What this is

A network-wide DNS-based ad/tracker blocker built from scratch in Java +
Spring Boot, running on a rooted Android device. Devices on the network point
their DNS settings at the host device's static IP, the app intercepts DNS
lookups, checks each domain against a blocklist, and either kills the request (ad/tracker) or forwards it upstream
(everything else).

Any spare rooted Android phone or tablet works as the host — this was
originally built and tested on an old low-spec Samsung j2 pro to prove that even
years-old, underpowered hardware is enough to run this reliably.

## What's here

The code is organised by feature. Each package owns its entity, repository,
service and REST endpoints, and only its service (and any events) is public:

| Package            | What it does                                                                                                                                                                                                                          |
|--------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `dns`              | `DnsUdpServer` opens a raw UDP socket, parses DNS queries with dnsjava, and either replies NXDOMAIN (blocked) or forwards to the upstream resolver (allowed). If the upstream lookup fails it replies SERVFAIL so clients don't hang. |
| `blocklist`        | `BlocklistService` loads a large hosts-style list into memory and caches the user's BLOCK/ALLOW rules too, so a DNS lookup never touches the database.                                                                                |
| `rules`            | `DomainRuleService` validates and saves BLOCK/ALLOW rules and publishes `DomainRuleSavedEvent` / `DomainRuleDeletedEvent`. `blocklist` applies them to its cache after the transaction commits.                                       |
| `query`            | `QueryLogWriter` buffers query log entries and writes them in batches every 2 seconds. Entries older than the retention period are deleted daily at 04:00.                                                                            |
| `stats`            | Aggregates counts from `blocklist` and `query`.                                                                                                                                                                                       |
| `common`, `config` | Shared domain-name helpers and the typed `sinkhole.*` configuration.                                                                                                                                                                  |

Rules and query history are stored in an H2 file database, so they survive
restarts. The schema is managed by Flyway: migrations live in
`src/main/resources/db/migration` and run on startup, and Hibernate only
validates that the entities match (`ddl-auto=validate`). To change the schema,
add a new `V<n>__description.sql` file; never edit one that has already run.
A database created by an older version without Flyway is baselined at V1 on
first start, so only the newer migrations run on it. Dependencies only point one way: `dns` → `blocklist` → `rules`,
`dns` → `query`, and `stats` → `blocklist` + `query`.

### API

| Method | Path                              | What it does                                                        |
|--------|-----------------------------------|---------------------------------------------------------------------|
| GET    | `/api/stats`                      | Blocklist size, total and blocked query counts                      |
| GET    | `/api/logs`                       | Last 100 queries                                                    |
| GET    | `/api/rules`                      | All BLOCK/ALLOW rules                                               |
| POST   | `/api/rules/block`                | Body `{"domain": "ads.example.com"}`. Adds or updates a BLOCK rule  |
| POST   | `/api/rules/allow`                | Body `{"domain": "ads.example.com"}`. Adds or updates an ALLOW rule |
| DELETE | `/api/rules/{id}`                 | Deletes a rule (404 if it doesn't exist)                            |
| GET    | `/api/blocklist/check?domain=...` | Whether a domain is currently blocked                               |
| POST   | `/api/blocklist/reload`           | Re-reads the `blocklist/` directory without a restart               |

Errors come back as JSON problem details with a 400 or 404 status.

### Configuration

Settings live in `src/main/resources/application.yml`. Each value reads an
environment variable and falls back to a default, e.g.
`listen-port: ${SINKHOLE_LISTEN_PORT:5300}`.

To change a value on one machine, set the variable in a `.env` file in the
directory the app is started from. Copy the template to get started:

```bash
cp .env.example .env
```

`.env` is git-ignored, so `git pull` never touches it. Real environment
variables override `.env`, and command-line arguments override everything,
e.g. `java -jar target/dns-sinkhole.jar --sinkhole.listen-port=53`.

| Variable                             | Property                             | Default     | Meaning                                             |
|--------------------------------------|--------------------------------------|-------------|-----------------------------------------------------|
| `SINKHOLE_LISTEN_PORT`               | `sinkhole.listen-port`               | `5300`      | UDP port for DNS. Use `53` on a rooted device       |
| `SINKHOLE_UPSTREAM_DNS`              | `sinkhole.upstream-dns`              | `1.1.1.1`   | Upstream resolver for allowed domains               |
| `SINKHOLE_UPSTREAM_PORT`             | `sinkhole.upstream-port`             | `53`        | Port of the upstream resolver                       |
| `SINKHOLE_UPSTREAM_TIMEOUT`          | `sinkhole.upstream-timeout`          | `3s`        | Upstream lookup timeout                             |
| `SINKHOLE_WORKER_THREADS`            | `sinkhole.worker-threads`            | `4`         | Threads handling DNS queries                        |
| `SINKHOLE_QUEUE_CAPACITY`            | `sinkhole.queue-capacity`            | `1000`      | Pending queries before new ones are dropped         |
| `SINKHOLE_BLOCKLIST_DIR`             | `sinkhole.blocklist.dir`             | `blocklist` | Directory (or single file) of hosts-style lists     |
| `SINKHOLE_QUERY_LOG_RETENTION_DAYS`  | `sinkhole.query-log.retention-days`  | `7`         | Days of query history to keep. `0` keeps everything |
| `SINKHOLE_QUERY_LOG_BUFFER_CAPACITY` | `sinkhole.query-log.buffer-capacity` | `10000`     | Log entries held in memory between writes           |
| `SERVER_PORT`                        | `server.port`                        | `8080`      | HTTP port for the REST API                          |
| `DB_URL`                             | `spring.datasource.url`              | `jdbc:h2:file:./data/sinkhole;AUTO_SERVER=TRUE` | H2 database location |
| `DB_USERNAME` / `DB_PASSWORD`        | `spring.datasource.username/password`| `sa` / empty | Database credentials                               |

### Profiles

`application.yml` holds the defaults, which suit running on a PC (DNS on port 5300, no root needed). The
`prod` profile in `application-prod.yml` overrides only what differs on the device:
port 53, two worker threads and three days of query history.

A profile is chosen when the app starts, not when it's cloned or built, so
the same jar runs both ways:

```bash
java -jar target/dns-sinkhole.jar                                   # PC defaults
java -jar target/dns-sinkhole.jar --spring.profiles.active=prod     # device
```

The `prod` defaults apply only to variables you leave unset, so keep
`SINKHOLE_LISTEN_PORT`, `SINKHOLE_WORKER_THREADS` and
`SINKHOLE_QUERY_LOG_RETENTION_DAYS` commented out in `.env` unless you mean
to override the profile.

## Why rooting is necessary

Standard DNS clients (routers, phones, laptops) always query **port 53** —
there's no OS-level setting anywhere to tell a device "use a different port."
Port 53 is privileged (<1024), and Termux without root cannot bind to it.

Two options existed: run on a high port (5300) and try to redirect 53→5300 at
the network level, or root the device and bind port 53 directly. If the device isn't a
daily driver, rooting will be the simpler, more direct fix — no
router cooperation or userspace redirect tooling required. Once rooted, this
project runs the DNS listener straight on port 53 (set by the `prod`
profile, see [Profiles](#profiles)), so devices need
nothing beyond a normal DNS server IP setting.

*(A Raspberry Pi is the more conventional choice here since it's Linux with
root by default and skips this whole detour — using an old Android phone
instead was the point of this project,
however can be run anywhere and isn't tied to any specific device.)*

## Setup

### 1. Root the device and install Termux

Root access is required for step 4 below. Rooting steps vary by exact devices
model/bootloader — not covered here.

Install Termux from **F-Droid**, could be from the Play Store (however Play Store wasn't used to download the app, so
try this at your own risk):
https://f-droid.org/en/packages/com.termux/

### 2. Initial Termux setup

```bash
pkg update && pkg upgrade
termux-setup-storage
pkg install openssh openjdk-17 maven git wget
```

### 3. Set up SSH so you can work from your PC instead of the device screen

Inside Termux:

```bash
sshd
passwd        # set a password when prompted
whoami        # note your username, e.g. u0_a158
ifconfig      # note the devices's IP under wlan0
```

From your PC (same Wi-Fi):

```bash
ssh -p 8022 <username>@<device-ip>
```

e.g. `ssh -p 8022 u0_a158@192.168.1.10`, then enter the password you set.
You should land on the Termux welcome banner:
Welcome to Termux!

Docs: https://termux.dev/docs
Donate: https://termux.dev/donate
Community: https://termux.dev/community

Note: `sshd` needs to be re-run each time Termux is fully closed and reopened
— it doesn't persist across restarts by default.

### 4. Give the device a fixed local IP

So the IP you SSH/connect to never changes, set a **DHCP/static lease** on
your router for the device's Wi-Fi MAC address (Settings → About device →
Status → Wi-Fi MAC address).

### 5. Get the project onto the device

Clone it directly on the device (simplest — no manual file transfer needed):

```bash
git clone https://github.com/Daniel3886/RootDNS.git
cd RootDNS
```

Download one or more real blocklists into the `blocklist/` directory (the repo
ships with a handful of sample domains only, not a full list). Every regular
file in that directory is loaded at startup:

```bash
wget -O blocklist/hosts.txt https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts
```

### 6. Build

Directly on the device (slower, no transfer step):

```bash
mvn clean package -DskipTests
```

Or build on your PC (faster) and copy just the jar over instead:

```bash
# on your PC, inside the project folder:
mvn clean package -DskipTests
scp -P 8022 target/dns-sinkhole.jar <username>@<device-ip>:~/RootDNS/target/
```

Or skip building and download a signed release jar (see
[Releases](#releases) for what the checks prove):

```bash
cd ~/RootDNS && mkdir -p target && cd target
base=https://github.com/Daniel3886/RootAdBlocker/releases/latest/download
wget -O dns-sinkhole.jar "$base/dns-sinkhole.jar"
wget -O dns-sinkhole.jar.sha256 "$base/dns-sinkhole.jar.sha256"
sha256sum -c dns-sinkhole.jar.sha256      # must print "dns-sinkhole.jar: OK"
```

Run the same commands again to update, then restart the app.

### 7. Run

```bash
./run-android.sh
```

The script starts the jar as root with the `prod` profile, which is what
lets it bind port 53. Extra arguments are passed through, e.g.
`./run-android.sh --sinkhole.upstream-dns=9.9.9.9`.

Expected output:

Loaded <N> domains into the static blocklist
DNS sinkhole listening on UDP port 53

Keep it alive in the background: run `termux-wake-lock` first, disable
battery optimization for Termux in Android settings, and keep the phone
plugged in.

### 8. Point a device at it

On the client device (phone/laptop), set its DNS server manually to the selected devices
static IP. It'll now resolve normally for everything except domains on the
blocklist, which will fail to load.

Check it's working from your PC:

```bash
http://<phone-ip>:8080/api/stats
```

## Releases

Pushing a tag such as `v0.3.0` runs `.github/workflows/release.yml`, which:

1. Fails unless the tag matches `<version>` in `pom.xml`.
2. Runs `mvn -B verify` (tests and Spotless, same as CI) and builds the jar.
3. Writes `dns-sinkhole.jar.sha256`.
4. Signs the jar with a [GitHub artifact attestation](https://docs.github.com/en/actions/security-for-github-actions/using-artifact-attestations/using-artifact-attestations-to-establish-provenance-for-builds).
   The signature is made with a short-lived Sigstore certificate tied to this
   repository and workflow, so there is no signing key to store or leak.
5. Publishes both files to GitHub Releases. The file names are the same in
   every release, so `releases/latest/download/dns-sinkhole.jar` always serves
   the newest jar.

### Cutting a release

```bash
# bump <version> in pom.xml to 0.3.0, merge that to main, then:
git checkout main && git pull
git tag v0.3.0
git push origin v0.3.0
```

### Verifying a jar

The checksum catches a corrupted or swapped download, but only if the
`.sha256` file itself is trustworthy, since both come from the same release:

```bash
sha256sum -c dns-sinkhole.jar.sha256
```

The attestation proves the jar was built by this repository's release
workflow from a tagged commit, and not uploaded by hand. Check it with the
GitHub CLI (`pkg install gh` in Termux, then `gh auth login` once):

```bash
gh attestation verify dns-sinkhole.jar \
  --repo Daniel3886/RootAdBlocker \
  --signer-workflow Daniel3886/RootAdBlocker/.github/workflows/release.yml
```

It prints `Verification succeeded!` for a genuine release jar. Anything else
means the jar did not come from this workflow: don't run it.

Jars attached to releases before this workflow existed (`v0.1.0`) have no
checksum or attestation.
