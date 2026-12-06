<p align="center">
  <img src="https://raw.githubusercontent.com/pcxgg/branding/main/xhomes/branding/BANNER.png" alt="xHomes" width="800">
</p>

<p align="center">
  <a href="https://github.com/pcxgg/xhomes/actions/workflows/ci.yml"><img src="https://github.com/pcxgg/xhomes/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="https://github.com/pcxgg/xhomes/releases"><img src="https://img.shields.io/github/v/release/pcxgg/xhomes?style=flat" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Spigot%20%7C%20Paper%20%7C%20Folia-1.21%2B-blue" alt="Spigot, Paper and Folia 1.21+">
  <img src="https://img.shields.io/badge/Java-21%2B-orange" alt="Java 21+">
</p>

<!-- TEMPLATE-SAMPLE: describe your plugin here, then delete this comment. Two short paragraphs:
     what it is and does, then who it is for or what server owners can shape with it. A product
     page, not release notes: no "new in", "now supports" or version history. -->

xHomes remembers when every player joined your server and how often, and lets staff look
it up with one command. It works on a single server out of the box, with no database to set up.

On a network, point every server at one MySQL or MariaDB database and the counts are shared,
while PlaceholderAPI and a Discord webhook carry the numbers to the rest of your setup.

## Contents

- [Features](#features)
- [Downloads](#downloads)
- [Platforms](#platforms)
- [Installation](#installation)
- [Commands](#commands)
- [Permissions](#permissions)
- [Configuration](#configuration)
- [Storage](#storage)
- [PlaceholderAPI](#placeholderapi)
- [Metrics](#metrics)
- [Building and testing](#building-and-testing)
- [Support](#support)
- [License](#license)

## Features

<!-- TEMPLATE-SAMPLE: about a dozen lines, each a benefit in plain words. -->

- **Join history** - how often each player joined, and when they were last online
- **Lookups** - `/xh seen <player>` for anyone who has ever joined
- **Welcome back** - returning players are greeted with their join count
- **One jar for Spigot, Paper and Folia** - from 1.21.1 to 26.3
- **No setup** - SQLite by default; MySQL or MariaDB to share data between servers
- **Integrations** - PlaceholderAPI placeholders and Discord webhook messages
- **Your words** - every message is in `messages.yml`, in MiniMessage format
- **Safe reloads** - a broken config.yml never stops the plugin; the last working one is kept

## Downloads

Every jar is attached to each [GitHub release](https://github.com/pcxgg/xhomes/releases).

| Jar | Goes on | Needed when |
|-----|---------|-------------|
| `XHomes-<version>.jar` | Spigot, Paper or Folia server | Always |

The SpigotMC page carries the server jar only; every other jar is on GitHub.

## Platforms

One backend jar for Spigot, Paper and Folia. It picks its scheduler and text layer at startup.

| Platform | Versions |
|----------|----------|
| Paper | 1.21.1 to 26.3 |
| Folia | 1.21.x to 26.3 |
| Spigot | 1.21.1 to 26.3 |

Every release is tested by hand and by an automated end-to-end suite that boots real Paper, Folia
and Spigot servers and plays through them with bots; [docs/RELEASE-CHECKLIST.md](docs/RELEASE-CHECKLIST.md)
lists what is checked.

Requirements:

- Java 21 or newer (Minecraft 26.x servers need Java 25 themselves).
- Nothing else for a single server: SQLite and its driver are part of every Spigot and Paper
  server, and the connection pool is shaded into the jar.
- A MySQL or MariaDB database only if several servers must share the data.
- Optional: PlaceholderAPI.

## Installation

1. Put `XHomes-<version>.jar` in your server's `plugins` folder.
2. Start the server once. `plugins/XHomes/config.yml` and `messages.yml` are created.
3. Adjust `config.yml` if you like; the defaults work as they are.
4. Run `/xh reload`.

## Commands

The command is `/xhomes`, or `/xh` for short.

<!-- TEMPLATE-SAMPLE: the seen row is the sample feature; list your own commands. -->
| Command | Permission | What it does |
|---------|------------|--------------|
| `/xh help` | none | Lists the commands you may use |
| `/xh seen <player>` | `xhomes.seen` | When a player was last online and how often they joined |
| `/xh info` | `xhomes.info` | Version, platform and database state |
| `/xh reload` | `xhomes.reload` | Reloads `config.yml` and the messages |

## Permissions

<!-- TEMPLATE-SAMPLE: the seen row is the sample feature; list your own permissions. -->
| Permission | Default | Grants |
|------------|---------|--------|
| `xhomes.admin` | op | Everything below |
| `xhomes.seen` | everyone | `/xh seen` |
| `xhomes.info` | op | `/xh info` |
| `xhomes.reload` | op | `/xh reload` |
| `xhomes.notify` | op | A notice on join when a newer release is out |

## Configuration

A plain install needs no changes. These are the settings most servers look at:

```yaml
# Language of the messages: messages.yml for English, messages_<language>.yml otherwise.
language: "en"

# TEMPLATE-SAMPLE: the sample feature.
seen:
  enabled: true
  welcome-back: true

storage:
  type: "sqlite"          # or "mysql" for MySQL and MariaDB
```

Optional features, each switched in `config.yml`:

| Setting | Default | What it does |
|---------|---------|--------------|
| `update-checker.enabled` | `true` | Logs a newer release on startup and tells players with `xhomes.notify` |
| `metrics.enabled` | `true` | Anonymous usage statistics on bStats (see [Metrics](#metrics)) |
| `webhooks.enabled` | `false` | Discord messages for events; set `webhooks.url` |
| `debug` | `false` | Extra detail in the console |

Every message is in `messages.yml`, in [MiniMessage](https://docs.advntr.dev/minimessage/format)
format. A value xHomes cannot use is replaced by its default and reported in the console
and by `/xh reload`; a `config.yml` that cannot be read at all is replaced by the last one
that worked (`config.last-good.yml`).

## Storage

SQLite (`plugins/XHomes/data.db`) is the default. MySQL and MariaDB are supported for shared
data; the MySQL driver comes with Spigot and Paper.

<!-- TEMPLATE-SAMPLE: players is the sample feature's table; list your own. -->
Tables (with the default prefix `xhomes_`): `schema_version` and `players`. The schema is
versioned and migrated on startup. Changes are kept in memory and written in the background, so a
slow or unreachable database never holds up the game; they are retried until the database is
back.

## PlaceholderAPI

<!-- TEMPLATE-SAMPLE: joins and first_seen are the sample feature's placeholders. -->
With PlaceholderAPI installed: `%xhomes_version%`, and for a player `%xhomes_joins%` and
`%xhomes_first_seen%`.

## Metrics

xHomes uses [bStats](https://bstats.org/) to collect anonymous usage statistics (server
count, versions and so on). No personal or server-identifying data is collected. To opt out, set
`metrics.enabled: false` in `config.yml`, or `enabled: false` in `plugins/bStats/config.yml` to
switch bStats off for every plugin on the server.

## Building and testing

```bash
git clone https://github.com/pcxgg/xhomes.git
cd xhomes
./gradlew build
```

The server jar is `xhomes-backend/build/libs/XHomes-<version>.jar`.
Building needs JDK 25 (the tests run on the Minecraft 26.3 API); the plugin itself is Java 21
bytecode.

The build uses pcxgg forks of MockBukkit and plugwright for Minecraft 26.3, which are not
published. CI builds them with `.github/actions/bootstrap-forks`; locally, publish them to
`~/.m2` the same way.

End-to-end tests boot a real server and drive it with bots. They need Node.js and a plugwright
checkout next to this repository (`../plugwright`):

```bash
./gradlew :xhomes-backend:plugwrightTest          # Paper 26.3 build 181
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
`-PtestFiles=<spec>` picks a single spec; ports are set with `-Pe2ePort`, `-Pe2eFoliaPort`,
`-Pe2eSpigotPort` and the matching `...RconPort` properties. CI runs the unit tests only.

Before a release, go through [docs/RELEASE-CHECKLIST.md](docs/RELEASE-CHECKLIST.md): it lists the
end-to-end runs and what is checked by hand (an older server, a network with a shared database,
PlaceholderAPI, the webhook, bStats and the GitHub workflows).

## Support

Found a bug or want a feature? [Open an issue](https://github.com/pcxgg/xhomes/issues).

xHomes is free and open source. If it is useful on your server, a donation helps keep it
maintained.

<p align="center">
  <a href="https://www.paypal.com/donate/?hosted_button_id=LU5GCGRG985YY"><img src="https://raw.githubusercontent.com/pcxgg/branding/main/xhomes/branding/DONATE.png" alt="Support development: donate with PayPal" width="300"></a>
</p>

## License

MIT; see [LICENSE](LICENSE).
