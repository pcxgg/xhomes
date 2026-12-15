<p align="center">
  <img src="https://raw.githubusercontent.com/pcxgg/branding/main/xhomes/branding/BANNER.png" alt="xHomes" width="800">
</p>

<p align="center">
  <a href="https://github.com/pcxgg/xhomes/actions/workflows/ci.yml"><img src="https://github.com/pcxgg/xhomes/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="https://github.com/pcxgg/xhomes/releases"><img src="https://img.shields.io/github/v/release/pcxgg/xhomes?style=flat" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Spigot%20%7C%20Paper%20%7C%20Folia-1.21%2B-blue" alt="Spigot, Paper and Folia 1.21+">
  <img src="https://img.shields.io/badge/Java-21%2B-orange" alt="Java 21+">
</p>

xHomes lets players save the places that matter to them as named homes and teleport back with
one command. It works on a single server out of the box, with no database to set up.

You decide how many homes each rank may have: a number for everyone, higher numbers for the
ranks you name, each handed out as a permission by whatever permissions plugin you use.

## Contents

- [Features](#features)
- [Downloads](#downloads)
- [Platforms](#platforms)
- [Installation](#installation)
- [Commands](#commands)
- [Permissions](#permissions)
- [Configuration](#configuration)
- [Home limits](#home-limits)
- [Storage](#storage)
- [PlaceholderAPI](#placeholderapi)
- [Update notices](#update-notices)
- [For developers](#for-developers)
- [Metrics](#metrics)
- [Building and testing](#building-and-testing)
- [Support](#support)
- [License](#license)

## Features

- **Named homes** - `/sethome base` where you stand, `/home base` to come back
- **A default home** - `/sethome` and `/home` without a name, for players who want just one
- **The commands players know** - `/home`, `/sethome`, `/delhome` and `/homes`, each one
  renamable or switched off when another plugin has the name
- **A limit per rank** - a number of homes for everyone and a higher one for each rank you name
- **Ranks are permissions** - works with any permissions plugin, with nothing to hook into
- **Nothing is taken away** - lowering a limit stops new homes and keeps the ones players have
- **One jar for Spigot, Paper and Folia** - from 1.21.1 to 26.3
- **No setup** - SQLite by default; MySQL or MariaDB if you prefer a database server
- **Never waits for the database** - homes are kept in memory, and changes made while the
  database is unreachable are saved when it is back, even across a restart
- **Integrations** - PlaceholderAPI placeholders, Discord webhook messages, events for other plugins
- **Your words** - every message is in `messages.yml`, in MiniMessage format
- **Safe reloads** - a broken config.yml never stops the plugin; the last working one is kept

## Downloads

Every jar is attached to each [GitHub release](https://github.com/pcxgg/xhomes/releases).

| Jar | Goes on | Needed when |
|-----|---------|-------------|
| `xHomes-<version>.jar` | Spigot, Paper or Folia server | Always |

The SpigotMC page carries the server jar only; every other jar is on GitHub.

## Platforms

One backend jar for Spigot, Paper and Folia. It picks its scheduler and text layer at startup.

| Platform | Versions |
|----------|----------|
| Paper | 1.21.1 to 26.3 |
| Folia | 1.21.4 to 26.3 |
| Spigot | 1.21.1 to 26.3 |

Every release is tested by hand and by an automated end-to-end suite that boots real Paper, Folia
and Spigot servers and plays through them with bots, on 1.21.1, 1.21.4, 1.21.11, 26.1.2, 26.2 and
26.3 (Folia from 1.21.4); [docs/RELEASE-CHECKLIST.md](docs/RELEASE-CHECKLIST.md) lists what is
checked.

Requirements:

- Java 21 or newer (Minecraft 26.x servers need Java 25 themselves).
- Nothing else for a single server: SQLite and its driver are part of every Spigot and Paper
  server, and the connection pool is shaded into the jar.
- A MySQL or MariaDB database only if you would rather use one than the built-in SQLite file.
- Optional: PlaceholderAPI.

## Installation

1. Put `xHomes-<version>.jar` in your server's `plugins` folder.
2. Start the server once. `plugins/xHomes/config.yml` and `messages.yml` are created.
3. Adjust `config.yml` if you like; the defaults work as they are.
4. Run `/xh reload`.

## Commands

The command is `/xhomes`, or `/xh` for short. The home subcommands also have a short command of
their own for players; each one can be renamed or switched off under `short-commands` in
`config.yml`, for when another plugin uses the same name (a name that is taken is skipped and
reported in the console).

| Command | Permission | What it does |
|---------|------------|--------------|
| `/xh help` | none | Lists the commands you may use |
| `/xh home [name]` | `xhomes.home` | Teleports you to a home; without a name, to your default home |
| `/xh set [name]` | `xhomes.set` | Sets a home where you stand, or moves the home of that name here |
| `/xh delete <name>` | `xhomes.delete` | Deletes a home |
| `/xh list` | `xhomes.list` | Lists your homes and how many you may have |
| `/home [name]` | `xhomes.home` | Short for `/xh home` |
| `/sethome [name]` | `xhomes.set` | Short for `/xh set` |
| `/delhome <name>` | `xhomes.delete` | Short for `/xh delete` |
| `/homes` | `xhomes.list` | Short for `/xh list` |
| `/xh info` | `xhomes.info` | Version, platform and database state |
| `/xh reload` | `xhomes.reload` | Reloads `config.yml` and the messages |
| `/xh changelog` | `xhomes.changelog` | The recent releases and what changed |
| `/xh language download <code>` | `xhomes.language` | Downloads a translation of the messages |
| `/xh report [notes]` | `xhomes.report` | Shows an error report, and sends it with `/xh report confirm` |

A home name is up to 32 letters, digits, `-` or `_`, and upper and lower case are the same name.
`/xh tp` is short for `/xh home`, `/xh del` and `/xh remove` for `/xh delete`, `/xh homes` for
`/xh list` and `/xh version` for `/xh info`.

## Permissions

| Permission | Default | Grants |
|------------|---------|--------|
| `xhomes.admin` | op | `xhomes.home` to `xhomes.notify` below |
| `xhomes.home` | everyone | `/xh home` and `/home` |
| `xhomes.set` | everyone | `/xh set` and `/sethome` |
| `xhomes.delete` | everyone | `/xh delete` and `/delhome` |
| `xhomes.list` | everyone | `/xh list` and `/homes` |
| `xhomes.info` | op | `/xh info` |
| `xhomes.reload` | op | `/xh reload` |
| `xhomes.changelog` | op | `/xh changelog` |
| `xhomes.language` | op | `/xh language download` |
| `xhomes.report` | op | `/xh report` |
| `xhomes.notify` | op | A notice on join about a newer release, announcements and known problems |
| `xhomes.limit.<rank>` | nobody | The number of homes set for that rank (see [Home limits](#home-limits)) |
| `xhomes.bypass` | nobody | No limit on homes; not part of `xhomes.admin`, so grant it explicitly |

## Configuration

A plain install needs no changes. These are the settings most servers look at:

```yaml
# Language of the messages: messages.yml for English, messages_<language>.yml otherwise.
language: "en"

homes:
  default-name: "home"    # the home /xh set and /xh home mean without a name
  default-limit: 3        # homes for a player without a rank
  limits: {}              # homes per rank, see Home limits below

storage:
  type: "sqlite"          # or "mysql" for MySQL and MariaDB
```

Optional features, each switched in `config.yml`:

| Setting | Default | What it does |
|---------|---------|--------------|
| `service.enabled` | `true` | Release notices and the commands that use the PCX service (see [Update notices](#update-notices)); each part has its own switch under `service` |
| `metrics.enabled` | `true` | Anonymous usage statistics on bStats (see [Metrics](#metrics)) |
| `webhooks.enabled` | `false` | A Discord message when a player sets a new home; set `webhooks.url` |
| `short-commands.<command>.enabled` | `true` | Registers `/home`, `/sethome`, `/delhome` or `/homes` (under `home`, `set`, `delete`, `list`); `name` and `aliases` rename it |
| `debug` | `false` | Extra detail in the console |

To give `/home` another name, for example when Essentials should keep its own:

```yaml
short-commands:
  home:
    enabled: true
    name: "h"
    aliases: ["gohome"]
```

Every message is in `messages.yml`, in [MiniMessage](https://docs.advntr.dev/minimessage/format)
format. A value xHomes cannot use is replaced by its default and reported in the console
and by `/xh reload`; a `config.yml` that cannot be read at all is replaced by the last one
that worked (`config.last-good.yml`).

### Languages

Set `language` in `config.yml` to one of these codes, or download another with
`/xh language download <code>` and then set it. A message missing from a translation is
shown in English.

| Code | Language | File |
|------|----------|------|
| `en` | English | `messages.yml` |

To change the wording, edit `messages.yml`. To translate xHomes yourself, copy `messages.yml` to
`messages_<code>.yml` and edit the text; [open an issue](https://github.com/pcxgg/xhomes/issues)
if you would like it bundled.

## Home limits

Every player may have `homes.default-limit` homes. To give a rank more, name it under
`homes.limits` and give its permission to the group in your permissions plugin:

```yaml
homes:
  default-limit: 3
  limits:
    vip: 5
    mvp: 10
```

With this, players with `xhomes.limit.vip` may have 5 homes and players with
`xhomes.limit.mvp` 10. Rank names are yours to choose. A player with several ranks gets the
highest number, a rank never lowers the default, and `xhomes.bypass` removes the limit. The rank
permissions are created when the plugin starts and on `/xh reload`; nobody has them until you
grant them, operators included.

A limit only stops new homes. A player who has more homes than their limit, because you lowered
it or they lost a rank, keeps and can use all of them, and can move or delete them.

## Storage

SQLite (`plugins/xHomes/data.db`) is the default. MySQL and MariaDB are supported too; the MySQL
driver comes with Spigot and Paper.

For a database on another machine, switch on `storage.mysql.ssl`. With `ssl-verify: true` (the
default) xHomes also checks the database server's certificate and that it is for the host you
set, so nobody in between can pose as the database. A certificate from a public authority works
as it is; for a self-signed one or your own authority, give the driver a trust store under
`storage.mysql.properties`:

```yaml
storage:
  mysql:
    ssl: true
    ssl-verify: true
    properties:
      # MySQL Connector/J (the driver Spigot, Paper and Folia ship)
      trustCertificateKeyStoreUrl: "file:/path/to/truststore.p12"
      trustCertificateKeyStoreType: "PKCS12"
      trustCertificateKeyStorePassword: "changeit"
      # or, with MariaDB Connector/J: serverSslCert: "/path/to/ca.pem"
```

`ssl-verify: false` encrypts without checking. A config from before 1.0.1 that had `ssl: true`
is given `ssl-verify: false` on the update so it keeps connecting, with a warning in the console.

A home is a place in a world of the server it was set on. Give each server its own database or
its own `storage.table-prefix`, unless the servers really do share their worlds; servers that
do share one database hold each player to one limit between them, also when two add a home at the
same moment. A home whose world is not loaded stays stored, and its owner is told why it cannot be
used.

Tables (with the default prefix `xhomes_`): `schema_version` and `homes`. The schema is
versioned and migrated on startup. Changes are kept in memory and written in the background, so a
slow or unreachable database never holds up the game; they are retried until the database is
back, and are kept in `pending-writes.bin` meanwhile so that a restart does not lose them.

## PlaceholderAPI

With PlaceholderAPI installed:

| Placeholder | Shows |
|-------------|-------|
| `%xhomes_homes%` | How many homes the player has |
| `%xhomes_limit%` | How many they may have (empty while they are offline) |
| `%xhomes_names%` | The names of their homes, separated by commas |
| `%xhomes_version%` | The plugin version |

## Update notices

At start-up and every six hours xHomes asks the PCX service (`api.pcx.sh`) one question:
what is new for xHomes. Nothing about your server is sent. The answer is logged in the
console, and players with `xhomes.notify` are told when they join:

- a newer release, with a link to it;
- a warning when your Minecraft version needs a newer xHomes, or when your version has a
  known problem;
- announcements from the author, each one once.

When the service cannot be reached, nothing changes and nothing is shown. Switch it all off with
`service.enabled: false`, or one part at a time under `service` in `config.yml`. `/xh reload`
applies the switches at once: switching `updates`, `announcements` or `compatibility` on asks the
service right away, and switching all three off stops the six-hourly check.
A command whose part is switched off is left out of help and completion, and when typed it says
which setting switched it off.

Two commands use the service only when an admin runs them: `/xh language download <code>`
fetches a translation, checks it against its SHA-256 and saves it as `messages_<code>.yml` (an
edited copy is kept as a backup first), and `/xh report [notes]` prepares an error report
with the last error, the server and Java versions, and `config.yml` with passwords, addresses and
links stripped. You see it first (every line is in `plugins/xHomes/report-preview.txt`),
and it is only sent with `/xh report confirm`. The answer is a private link at
`paste.pcx.sh`, which you can pass on with a bug report; reports are deleted after 30 days.

## For developers

xHomes fires Bukkit events, on the main thread (the global region on Folia):

| Event | When |
|-------|------|
| `HomeTeleportEvent` | Before a player is teleported to a home; cancellable |
| `HomeSetEvent` | A new or moved home has been saved; `isCreated()` tells them apart |
| `HomeDeletedEvent` | A deleted home has been removed from the database |

The last two are fired once the database has the change, so after an outage they can arrive
late (`isLate()`), when the player may have left.

## Metrics

xHomes uses [bStats](https://bstats.org/plugin/bukkit/xHomes/35962) to collect anonymous
usage statistics (server count, versions and so on). No personal or server-identifying data is
collected. To opt out, set `metrics.enabled: false` in `config.yml`, or `enabled: false` in
`plugins/bStats/config.yml` to switch bStats off for every plugin on the server.

## Building and testing

```bash
git clone https://github.com/pcxgg/xhomes.git
cd xhomes
./gradlew build
```

The server jar is `xhomes-backend/build/libs/xHomes-<version>.jar`.
Building needs JDK 25 (the tests run on the Minecraft 26.3 API); the plugin itself is Java 21
bytecode.

The tests use a private test kit for Minecraft 26.3 (pcxgg forks of MockBukkit and plugwright),
fetched from `https://repo.pcx.sh/private` with a read token: set `PCX_REPO_TOKEN`, or put
`pcxPassword=<token>` in `~/.gradle/gradle.properties`. With the token, Maven Central and the
Gradle Plugin Portal are also reached through repo.pcx.sh's caches. Without one, build with
`-PskipTestKit` (Central and the Portal directly, MockBukkit from `~/.m2`, no end-to-end tasks);
that is what CI does for a pull request from a fork. `-PtestKitLocal[=<plugwright checkout>]`
takes the kit from `~/.m2` and links the e2e runner from a live checkout (default `../plugwright`)
instead. See `settings.gradle`.

End-to-end tests boot a real server and drive it with bots. They need Node.js; the runner comes
from repo.pcx.sh with the same token:

```bash
./gradlew :xhomes-backend:plugwrightTest          # Paper 26.3 build 273
./gradlew :xhomes-backend:plugwrightTestFolia     # Folia 26.3 build 30
./gradlew :xhomes-backend:plugwrightTestSpigot -PspigotJar=/path/to/spigot-26.3.jar
```

Without `-PspigotJar` the Spigot task builds Spigot build 4665 with BuildTools build 201 once
(needs git and network).

What is pinned: the Paper and Folia jars by build number and SHA-256, checked on every download;
BuildTools by build number and SHA-256, and the Spigot revision it builds. The Spigot jar that
BuildTools produces has no SHA-256 of its own, because BuildTools does not build it byte for byte
the same each time. A jar passed with `-PspigotJar` is checked only when you also pass
`-PspigotJarSha256=<hex>`; without it the run warns and uses the jar unchecked.
`-PtestFiles=<spec>` picks a single spec. Every server uses a port in 25630-25649;
`-Pe2eBlock=<base>` moves all of them by the same amount (to run a second checkout beside this
one), and `-Pe2ePort`, `-Pe2eFoliaPort`, `-Pe2eSpigotPort` with the matching `...RconPort` and
`...ServicePort` properties set one server's (the service port is where the server looks for the
PCX service; nothing listens there except a stand-in while `service.spec.ts` runs, so the
servers never reach `api.pcx.sh`). CI runs the unit tests only.

What the end-to-end suites cover, with the plugwright test kit on every server (any error or
stack trace in the server log that names xHomes fails the test that was running):

- `smoke.spec.ts`: the plugin starts, `/xh info` names the platform the server runs and the
  storage, `xhomes.info` is needed for it, the console is told homes need a player, and a
  config value it cannot use is reported on reload while the plugin keeps running.
- `homes.spec.ts`: setting, teleporting to, listing and deleting homes with `/xh` and with the
  short commands (and their completion), the default home, homes surviving a rejoin, the limit
  and a rank that raises it, a lowered limit after a reload, renaming a short command, and a
  name that is refused.
- `service.spec.ts`: with the PCX service unreachable the plugin runs as usual; against a local
  stand-in, `/xh changelog` and `/xh language download` make two anonymous requests and nothing
  else.

On demand, for a release (see [docs/RELEASE-CHECKLIST.md](docs/RELEASE-CHECKLIST.md)):

```bash
./gradlew :xhomes-backend:e2eMatrix -Pe2eJava21Home=/path/to/jdk-21 \
    -Pspigot1211Jar=... -Pspigot1214Jar=... -Pspigot12111Jar=... \
    -Pspigot2612Jar=... -Pspigot262Jar=... -PspigotJar=...   # smoke and homes on 17 servers
./gradlew :xhomes-backend:e2eLoad                              # 25 bots, 2 minutes, Paper/Folia/Spigot
./gradlew :xhomes-backend:e2eLoadMysql -Pe2eMysqlUrl=mysql://user:password@127.0.0.1:<port>/xhomes_e2e
./gradlew :xhomes-backend:e2eSoak                              # 30 minutes, heap trend
./gradlew :xhomes-backend:e2eSharedDb                          # two servers on one MariaDB
```

- `e2eMatrix` runs the smoke and homes suites on Paper 1.21.1, 1.21.4, 1.21.11, 26.1.2, 26.2 and
  26.3, Folia 1.21.4 to 26.3 and Spigot 1.21.1 to 26.3, each server pinned (the Spigot jars by
  the SHA-256 in `spigotBuiltSha256`; a jar you built yourself needs `-P<row>Sha256`), 1.21.x on
  Java 21. The summary is `xhomes-backend/build/reports/plugwright/matrix-versions.md`.
- `e2eLoad` puts 25 bots on the server for 2 minutes, each running `/sethome`, `/home` and
  `/homes` every few seconds besides walking and looking around, and fails below 18 TPS, on slow
  ticks, a disconnect or a bot death. `e2eLoadMysql` does the same on Paper with storage on the
  MySQL or MariaDB database you name (use a throwaway one: every bot's home is written there);
  `plugwrightTestMysql` runs the three suites above on it.
- `e2eSoak` is the load run for 30 minutes, judging whether the heap keeps growing.
- `e2eSharedDb` starts a throwaway MariaDB (MariaDB must be installed; the machine's own database
  is never used), a Paper and a Folia server that both keep their homes in it, and a Velocity in
  front of them that only moves the bot between the two: a home set on one server is listed and
  teleports on the other, counts towards the limit there at once, and a home deleted on one is
  gone on the other within the refresh interval.
- xHomes has no menus and no proxy module, so there is no menu snapshot, GUI fuzzer or proxy
  plugin run.

Before a release, go through [docs/RELEASE-CHECKLIST.md](docs/RELEASE-CHECKLIST.md): it lists the
end-to-end runs and what is checked by hand (an older server, a MySQL or MariaDB database, a permissions plugin,
PlaceholderAPI, the webhook, the PCX service, bStats and the GitHub workflows).

## Support

Found a bug or want a feature? [Open an issue](https://github.com/pcxgg/xhomes/issues).

xHomes is free and open source. If it is useful on your server, a donation helps keep it
maintained.

<p align="center">
  <a href="https://donate.pcx.sh"><img src="https://raw.githubusercontent.com/pcxgg/branding/main/xhomes/branding/DONATE.png" alt="Support development: donate with PayPal" width="300"></a>
</p>

## Also from PCX

Running a Discord for your server? [Kovu](https://kovu.gg) is our Discord bot and web dashboard for running communities.

## License

MIT; see [LICENSE](LICENSE).
