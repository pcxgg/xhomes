# Release checklist

What to check before tagging a release of xHomes. The unit tests and the end-to-end suite
cover a lot, but some things only a person with the real setup can check. The README promises
that every release is tested by hand and by the end-to-end suite; this list is what that means.
Tick it off for every release, and note anything you skipped in the release notes.

## Automated

- [ ] `./gradlew build` passes (unit tests, including `spigotTest`).
- [ ] The end-to-end suite passes on all three servers:
      `./gradlew :xhomes-backend:plugwrightTest`, `plugwrightTestFolia` and `plugwrightTestSpigot`.
- [ ] The storage contract tests pass against MySQL or MariaDB, not only SQLite: set
      `XHOMES_TEST_MYSQL_URL=mysql://user:password@127.0.0.1:3306/xhomes_test` and run
      `./gradlew :xhomes-common:test`. Without it those tests are skipped, not passed.

## By hand

- [ ] **An older server.** The jar is compiled against the oldest API the README names (1.21.1)
      but the end-to-end suite runs 26.3 only. Start a 1.21.x Paper server and a 1.21.x Spigot
      server with the jar: it enables without errors, the commands answer, a home is
      set and still there after a restart, and `/xh home` teleports to it.
- [ ] **MySQL or MariaDB on a real server.** With `storage.type: "mysql"`, homes are set, used and
      still there after a restart. With two servers on one database and one table prefix, a home
      set on one counts towards the limit on the other at once and is listed there within the
      refresh interval.
- [ ] **Short commands next to another homes plugin.** With Essentials (or another plugin that
      has `/home`, `/sethome`, `/delhome` or `/homes`) installed, the console names each taken
      short command once at startup and that plugin keeps it; renaming the short command under
      `short-commands` and running `/xh reload` makes the new name work without a restart, and a
      player's client completes it.
- [ ] **A real permissions plugin.** With LuckPerms (or the one the server uses), a group given
      `xhomes.limit.<rank>` gets that rank's limit, the rank permissions are offered by name, and
      an operator without them stays at the default limit.
- [ ] **A second world.** A home set in the Nether or another world teleports there; with that
      world unloaded or removed, the player is told and the home stays in `/xh list`.
- [ ] **PlaceholderAPI.** With PlaceholderAPI installed, each of the plugin's placeholders answers
      (`/papi parse me %xhomes_homes%`, `%xhomes_limit%`, `%xhomes_names%`), and the
      plugin starts cleanly without PlaceholderAPI too.
- [ ] **The Discord webhook.** Point `webhooks` at a test channel: one message arrives for each
      event that is switched on, with no mentions, and nothing arrives when it is off.
- [ ] **The update checker.** With `versions.json` on `main` naming a newer version, the console
      and an admin with `xhomes.notify` are told; with `update-checker.enabled: false`, nobody is.
- [ ] **bStats.** The server shows up on https://bstats.org/plugin/bukkit/xHomes/35937 within
      an hour of starting (`BSTATS_ID` is 35937).
- [ ] **GitHub.** On the first push the CI workflow and the bootstrap-forks action go green. On
      the first tag the release workflow checks the tag against the version, takes the notes from
      `CHANGELOG.md` and attaches every jar.

## Publishing

- [ ] The version in `build.gradle`, the `CHANGELOG.md` section and `versions.json` agree.
- [ ] README and the SpigotMC page (`spigot-resource.bbcode`) describe what this release does.
- [ ] After the release is out, `versions.json` on `main` names it, so older installs hear of it.
