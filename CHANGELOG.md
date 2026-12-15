# Changelog

All notable changes to xHomes will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

The release workflow publishes the section whose heading matches the tagged version, so every
release needs a `## [X.Y.Z]` section here before its tag is pushed.

## [1.0.1] - Unreleased

### Security
- `storage.mysql.ssl: true` encrypted the connection to MySQL/MariaDB but did not check the
  database server's certificate, so someone able to intercept the traffic between the game
  server and a remote database could pose as the database. The new `storage.mysql.ssl-verify`
  (on by default) checks the certificate and that it is for the configured host
  (`VERIFY_IDENTITY` for MySQL Connector/J, `verify-full` for MariaDB Connector/J). A
  self-signed certificate or your own authority is trusted through a trust store given under
  `storage.mysql.properties`, as the comments in `config.yml` show.

### Changed
- `config.yml` is updated to version 3, with a backup of the old file. A config that had
  `ssl: true` gets `ssl-verify: false` written, so it keeps connecting as before, and the
  console warns once about the risk and how to switch the check on. This holds for every way
  of writing ssl on that xHomes reads (`true`, `yes` or `on`, quoted or not, any case), and
  when `config.yml` cannot be read or rewritten on the first start and xHomes falls back on
  `config.last-good.yml`. A config with ssl off just gains `ssl-verify: true`.
- A connection refused because the database's certificate does not verify now says so in
  plain words in the console (what failed, `ssl-verify`, the trust store properties, the docs),
  followed by the driver's own message.

## [1.0.0] - 2026-12-09

### Added
- Named homes: `/xh set [name]`, `/xh home [name]`, `/xh delete <name>` and `/xh list`, with a
  default home name for players who give none.
- The short commands `/home`, `/sethome`, `/delhome` and `/homes` for the same subcommands, with
  their permissions and completion. Each can be renamed, given aliases or switched off under
  `short-commands` in `config.yml`; a name another plugin already has is left to it and
  reported in the console.
- A limit on homes: `homes.default-limit` for everyone, a higher number per rank under
  `homes.limits` (each rank is the permission `xhomes.limit.<rank>`), and `xhomes.bypass` for no
  limit. A lowered limit keeps the homes players already have.
- One jar for Spigot and Paper 1.21.1 to 26.3 and Folia 1.21.4 to 26.3, with SQLite or
  MySQL/MariaDB storage that never holds up the game and keeps unsaved changes across a restart.
- PlaceholderAPI placeholders `%xhomes_homes%`, `%xhomes_limit%`, `%xhomes_names%` and
  `%xhomes_version%`.
- `HomeTeleportEvent` (cancellable), `HomeSetEvent` and `HomeDeletedEvent` for other plugins.
- A Discord webhook message when a player sets a new home, off by default.
- `/xh info` and `/xh reload`, and bStats metrics
  ([bstats.org/plugin/bukkit/xHomes/35962](https://bstats.org/plugin/bukkit/xHomes/35962)).
- Update notices from the PCX service (api.pcx.sh): a newer release, a warning when your
  Minecraft version needs a newer xHomes or your version has a known problem, and the author's
  announcements, in the console and on join for players with `xhomes.notify`. Nothing about
  your server is sent, and when the service cannot be reached nothing changes. Each part has its
  own switch under `service` in `config.yml`, applied at once by `/xh reload` (a check switched
  on asks right away; with all three off the six-hourly check stops).
- `/xh changelog` for the recent releases, `/xh language download <code>` for a translation of
  the messages, and `/xh report [notes]` for an error report that you read before
  `/xh report confirm` sends it, with passwords, addresses and links stripped from the config.
  A command whose `service` switch is off is left out of help and says which setting to turn on.
- Servers sharing one MySQL or MariaDB database hold a player to one home limit between them,
  also when two of them add a home at the same moment.

### Fixed
- SQLite: starting while another program (a backup, a database tool) has the database file open
  and locked waits for it instead of stopping with "Cannot prepare the database: [SQLITE_BUSY]
  The database file is locked".
- Two servers starting at the same moment on one new, empty MySQL or MariaDB database both start;
  the second no longer stops with "Cannot prepare the database: Duplicate entry '1' for key
  'PRIMARY'".
- MySQL/MariaDB uses whichever driver the server has (MySQL Connector/J, MariaDB Connector/J or
  Connector/J 5); a server with none gets one console message saying what to do, instead of a
  stack trace every ten seconds, and homes are unavailable as during any database outage.
