# RootAdBlocker (Spring Boot DNS blocker for rooted Android, with an Android app to run it)

## What this is

A network-wide DNS-based ad/tracker blocker built from scratch in Java +
Spring Boot, running on a rooted Android device. Devices on the network point
their DNS settings at the host device's static IP, the app intercepts DNS
lookups, checks each domain against a blocklist, and either kills the request (ad/tracker) or forwards it upstream
(everything else).

Any spare rooted Android phone or tablet works as the host — this was
originally built and tested on an old low-spec Samsung j2 pro to prove that even
years-old, underpowered hardware is enough to run this reliably.

You run it with the [Android app](#android-app): start and stop the blocker,
watch queries, manage rules and install updates from the phone. Termux
provides Java and the blocklist download. The [Setup](#setup) steps also show
how to run it from Termux by hand, which works the same way.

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
e.g. `java -jar dns-sinkhole.jar --sinkhole.listen-port=53`.

| Variable                             | Property                             | Default     | Meaning                                             |
|--------------------------------------|--------------------------------------|-------------|-----------------------------------------------------|
| `SINKHOLE_LISTEN_PORT`               | `sinkhole.listen-port`               | `5300`      | UDP port for DNS. Use `53` on a rooted device       |
| `SINKHOLE_UPSTREAM_DNS`              | `sinkhole.upstream-dns`              | `1.1.1.1`   | Upstream resolver for allowed domains               |
| `SINKHOLE_UPSTREAM_PORT`             | `sinkhole.upstream-port`             | `53`        | Port of the upstream resolver                       |
| `SINKHOLE_UPSTREAM_TIMEOUT`          | `sinkhole.upstream-timeout`          | `3s`        | Upstream lookup timeout                             |
| `SINKHOLE_WORKER_THREADS`            | `sinkhole.worker-threads`            | `4`         | Threads handling DNS queries                        |
| `SINKHOLE_QUEUE_CAPACITY`            | `sinkhole.queue-capacity`            | `1000`      | Pending queries before new ones are dropped         |
| `SINKHOLE_BLOCKLIST_DIR`             | `sinkhole.blocklist.dir`             | `blocklist` | Directory (or single file) of hosts-style lists. A built-in sample list is used if it's missing or empty |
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
pkg install openssh openjdk-17 wget
```

Java is the only thing the blocker needs. There's no clone and no Maven build
on the device.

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

With the [Android app](#android-app), do step 5 for the folder and the
blocklist, then the app does steps 6 and 7: tap **Update** in Settings, then
**Start** on Control. Read on to do them by hand in Termux.

### 5. Make the install folder

Run these in Termux, not as root, so the folder belongs to the Termux user
and you can still edit `.env` later:

```bash
mkdir -p ~/rootadblocker/blocklist ~/rootadblocker/data
cd ~/rootadblocker
```

The app finds everything relative to the folder it starts in, so the folder
holds the whole install:

```
~/rootadblocker/
  dns-sinkhole.jar   the app
  .env               optional settings, see Configuration
  blocklist/         hosts-style lists; every regular file is loaded
  config/            optional application-*.yml overrides
  data/              the H2 database (rules and query history)
```

Download one or more real blocklists into `blocklist/`:

```bash
wget -O blocklist/hosts.txt https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts
```

If `blocklist/` is missing or holds no domains, for example after a failed
download, the app logs a warning and loads a built-in sample list of a few
domains instead. It still starts, but it only blocks properly with a full list.

To change a setting, start from the template:

```bash
wget -O .env https://raw.githubusercontent.com/Daniel3886/RootAdBlocker/main/.env.example
```

### 6. Get the jar

Download it from the latest GitHub release:

```bash
wget -O dns-sinkhole.jar https://github.com/Daniel3886/RootAdBlocker/releases/latest/download/dns-sinkhole.jar
```

Or build it on your PC and copy it over:

```bash
# on your PC, inside the project folder:
mvn clean package -DskipTests
scp -P 8022 target/dns-sinkhole.jar <username>@<device-ip>:~/rootadblocker/
```

### 7. Run

```bash
su -c "cd $HOME/rootadblocker && $PREFIX/bin/java -jar dns-sinkhole.jar --spring.profiles.active=prod"
```

It runs as root with the `prod` profile, which is what lets it bind port 53.
`$HOME` and `$PREFIX` are inside double quotes, so Termux's shell fills them in
before `su` starts the root shell, which has a different home folder. Add
settings at the end, e.g. `--sinkhole.upstream-dns=9.9.9.9`.

Expected output:

Loaded <N> domains into the static blocklist from /data/data/com.termux/files/home/rootadblocker/blocklist
DNS sinkhole listening on UDP port 53

Keep it alive in the background: run `termux-wake-lock` first, disable
battery optimization for Termux in Android settings, and keep the phone
plugged in.

### Running from a clone (the old setup)

If you cloned the project and built it on the device, that still works:
`./run-android.sh` in the clone starts `target/dns-sinkhole.jar` the same way.
Building and updating the clone also needs `pkg install git maven`.
Don't run both at once, because only one can use port 53.

### Moving from a clone to the install folder

Your rules and query history live in the clone's `data/` folder, and the
database password in its `.env`. To carry them over, update the clone and run
the migration script as root:

```bash
cd ~/RootAdBlocker && git pull
su -c "sh $HOME/RootAdBlocker/scripts/migrate.sh"
```

It stops the blocker running from the clone, then copies into
`~/rootadblocker`:

| From the clone | Holds |
|---|---|
| `data/sinkhole.mv.db` | Your block and allow rules, and query history |
| `.env` | Database user and password, ports, upstream DNS |
| `config/` | Device-local overrides |
| `blocklist/` | Your lists. A file the install folder already has is kept |
| `target/dns-sinkhole.jar` | The jar, if the install folder has none yet |
| `data/installed-release` | The installed release tag, if there is one |

`.env` is copied exactly, because H2 stores the user and password inside the
database file: with a different `DB_PASSWORD` the copy fails to open with
"Wrong user name or password". If the install folder had its own `.env`, it's
kept as `.env.before-migration`. The script never prints `.env`.

The script refuses to run if the install folder already has a database, so
running it twice is safe. To use another folder, pass both paths:
`migrate.sh <old clone> <install folder>`.

To go back, stop the new install and start the clone again with
`./run-android.sh`. It still has its own database and `.env`. Keep it that
way: once a newer jar opens the copied database, Flyway may upgrade its
schema, and an older jar can then fail to start on it.

### 8. Point a device at it

On the client device (phone/laptop), set its DNS server manually to the selected devices
static IP. It'll now resolve normally for everything except domains on the
blocklist, which will fail to load.

Check it's working from your PC:

```bash
http://<phone-ip>:8080/api/stats
```

## Android app

`android/` holds a small Kotlin app (Android 7.1 and newer) that runs on the same
rooted phone and replaces the Termux commands above with buttons:

- **Control:** start, stop and restart the blocker through a root shell (it runs
  Java for you), with query counters and a plain-language activity log.
- **Queries:** the last 100 lookups, filterable by blocked or allowed. Tap one to
  allow, block or copy its domain.
- **Rules:** add, filter and delete your own block and allow rules.
- **Settings:** install the latest GitHub release (checked against GitHub's SHA-256
  digest, previous jar kept as `dns-sinkhole.jar.bak`), the install folder,
  the API port, and start on boot. **Copy from an old setup** runs
  `scripts/migrate.sh` for you, see
  [Moving from a clone](#moving-from-a-clone-to-the-install-folder).

| Control | Queries | Rules | Settings |
|---|---|---|---|
| ![Control screen](docs/screenshots/control.png) | ![Queries screen](docs/screenshots/queries.png) | ![Rules screen](docs/screenshots/rules.png) | ![Settings screen](docs/screenshots/settings.png) |

The screens above show sample data.

The app talks to the REST API on `127.0.0.1:8080` and needs root from Magisk and
Java from Termux (`pkg install openjdk-17`). It runs `dns-sinkhole.jar` from the
install folder, `~/rootadblocker` in the Termux home by default, so no clone or
Maven build is needed. Start refuses to run while a copy started from another
folder (such as an old clone) is still running, because both need port 53.
Copy its rules over first in Settings, then tap Stop and Start. If you start
without copying, the install folder gets a new empty database, and the copy
then refuses to replace it.

Download `rootadblocker.apk` from the
[latest release](https://github.com/Daniel3886/RootAdBlocker/releases/latest)
and open it on the phone. Every release is signed with the same key, so the
next one installs over it.

For testing a change, build a debug APK:

```bash
cd android
./gradlew spotlessApply   # formats the Kotlin code, which CI checks
./gradlew assembleDebug
```

or download the `rootadblocker-app` artifact from the **Android** workflow run
on GitHub Actions. Both are signed with a debug key, so they can't install
over a release, and a release can't install over them.

### Switching from a debug APK to a release

Android only installs an update signed with the same key as the installed
app. If you installed a debug APK, uninstall it once, then install
`rootadblocker.apk`. Uninstalling resets the app's own settings (install
folder, API port, start on boot), so check them in Settings afterwards. Your
rules, query history and `.env` live in the install folder, so they stay.
Blocking keeps running while you do this, because the blocker runs on its own.

## Releases

Pushing a tag like `v0.3.0` runs the **Release** workflow. It checks the tag is
three plain numbers (no `-rc1` suffix), that it matches
the version in `pom.xml`, builds and tests the jar and the app, signs the APK
with the release key, checks the signature with `apksigner`, and attaches
`dns-sinkhole.jar` and `rootadblocker.apk` to the GitHub release. The APK's
version comes from the tag: `v0.3.0` gives versionName `0.3.0` and versionCode
`3000`.

```bash
git tag v0.3.0
git push origin v0.3.0
```

### The signing key

Create it once, on your PC:

```bash
keytool -genkeypair -v -keystore rootadblocker-release.jks -alias rootadblocker -keyalg RSA -keysize 4096 -validity 10950
```

keytool asks for a password. The keystore is PKCS12, so the key uses the same
password. Back up the `.jks` file and the password somewhere other than GitHub,
such as a password manager. If you lose them, the next release can't install
over the old one, and everyone has to uninstall to update.

Then add four repository secrets. `gh secret set` without `--body` asks for the
value, so the password never lands in your shell history:

```bash
base64 < rootadblocker-release.jks | tr -d '\n' | gh secret set ANDROID_KEYSTORE_BASE64
gh secret set ANDROID_KEYSTORE_PASSWORD
gh secret set ANDROID_KEY_ALIAS --body rootadblocker
gh secret set ANDROID_KEY_PASSWORD
```

Only the Release workflow reads them, and only on a tag push. It decodes the
keystore into the runner's temporary folder and deletes it after the build.
To build a signed APK locally, set `RAB_KEYSTORE_FILE`,
`RAB_KEYSTORE_PASSWORD`, `RAB_KEY_ALIAS` and `RAB_KEY_PASSWORD` before
`./gradlew assembleRelease`. Without them a local release build uses the debug
key, and a release build on CI fails.
