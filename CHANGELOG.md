# Changelog

All notable changes to xHomes will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

The release workflow publishes the section whose heading matches the tagged version, so every
release needs a `## [X.Y.Z]` section here before its tag is pushed.

## [Unreleased]

### Added
- Named homes: `/xh set [name]`, `/xh home [name]`, `/xh delete <name>` and `/xh list`, with a
  default home name for players who give none.
- A limit on homes: `homes.default-limit` for everyone, a higher number per rank under
  `homes.limits` (each rank is the permission `xhomes.limit.<rank>`), and `xhomes.bypass` for no
  limit. A lowered limit keeps the homes players already have.
- One jar for Spigot, Paper and Folia 1.21.1 to 26.3, with SQLite or MySQL/MariaDB storage that
  never holds up the game and keeps unsaved changes across a restart.
- PlaceholderAPI placeholders `%xhomes_homes%`, `%xhomes_limit%`, `%xhomes_names%` and
  `%xhomes_version%`.
- `HomeTeleportEvent` (cancellable), `HomeSetEvent` and `HomeDeletedEvent` for other plugins.
- A Discord webhook message when a player sets a new home, off by default.
- `/xh info` and `/xh reload`, an update check and bStats metrics.
