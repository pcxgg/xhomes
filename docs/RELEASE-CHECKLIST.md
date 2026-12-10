# Release checklist

What to check before tagging a release of xHomes. The unit tests and the end-to-end suite
cover a lot, but some things only a person with the real setup can check. The README promises
that every release is tested by hand and by the end-to-end suite; this list is what that means.
Tick it off for every release, and note anything you skipped in the release notes.

## Automated

- [ ] `./gradlew build` passes (unit tests, including `spigotTest`).
- [ ] The end-to-end suite passes on all three servers, with the error watcher on (any server
      error naming xHomes fails a test):
      `./gradlew :xhomes-backend:plugwrightTest`, `plugwrightTestFolia` and `plugwrightTestSpigot`
      (`-PspigotJar=<spigot-26.3 jar> -PspigotJarSha256=<its hash>`, or BuildTools builds it).
- [ ] The version matrix passes: `./gradlew :xhomes-backend:e2eMatrix -Pe2eJava21Home=<JDK 21>`
      with the six Spigot jars (`-Pspigot1211Jar`, `-Pspigot1214Jar`, `-Pspigot12111Jar`,
      `-Pspigot2612Jar`, `-Pspigot262Jar`, `-PspigotJar`). It runs the smoke and homes suites on
      Paper 1.21.1 to 26.3, Folia 1.21.4 to 26.3 and Spigot 1.21.1 to 26.3 (17 servers); read
      `xhomes-backend/build/reports/plugwright/matrix-versions.md` and check that no row was left
      out (the run warns when a 1.21.x row has no JDK 21 or a Spigot row no jar).
- [ ] The load run passes: `./gradlew :xhomes-backend:e2eLoad` (25 bots running `/sethome`,
      `/home` and `/homes` for 2 minutes on Paper, Folia and Spigot), and the same with storage
      on a throwaway MariaDB or MySQL:
      `./gradlew :xhomes-backend:e2eLoadMysql -Pe2eMysqlUrl=mysql://user:password@127.0.0.1:<port>/<database>`.
- [ ] Two servers on one database: `./gradlew :xhomes-backend:e2eSharedDb` (a Paper and a Folia
      server on one throwaway MariaDB, behind a Velocity that only moves the bot): a home set on
      one is listed and teleports on the other, counts towards the limit there at once, and a
      delete on one is seen on the other.
- [ ] Before a release that changes storage, the cache or the save queue: the soak run,
      `./gradlew :xhomes-backend:e2eSoak -Pplugwright.env=local` (30 minutes on Paper). Its report
      (`build/reports/plugwright/kit/local/soak.md`) must say the heap trend is **flat**; a
      shorter run says INCONCLUSIVE, which is not a pass.
- [ ] The storage contract tests pass against MySQL or MariaDB, not only SQLite: set
      `XHOMES_TEST_MYSQL_URL=mysql://user:password@127.0.0.1:3306/xhomes_test` and run
      `./gradlew :xhomes-common:test`. Without it those tests are skipped, not passed.

## By hand

- [ ] **An older server, after a restart.** `e2eMatrix` covers starting, the commands, setting,
      listing and teleporting to homes on every supported version, but not a restart. On a 1.21.x
      Paper and a 1.21.x Spigot server: a home set before a restart is still there afterwards and
      `/xh home` teleports to it.
- [ ] **Two servers on one MySQL or MariaDB, after a restart.** (`e2eSharedDb` covers two servers
      on one database while they run.) Restart one of them: the homes set on either are still
      listed on both.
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
- [ ] **The PCX service.** On a test server with internet access: the start-up check is silent
      when there is nothing to say; `/xh changelog` lists the releases on api.pcx.sh;
      `/xh language download <code>` saves a file for a language the service has (and says
      so for one it has not); `/xh report` shows the stripped config and the preview file,
      and only `/xh report confirm` returns a paste.pcx.sh link (delete that test report
      afterwards with the pcx-api CLI). With `service.enabled: false` nothing reaches the service,
      and with the network cut the plugin starts and runs as before. (The unit tests and
      service.spec.ts cover the notices and commands against a stand-in; the e2e servers never
      reach the real service.)
- [ ] **bStats.** The server shows up on https://bstats.org/plugin/bukkit/xHomes/35962 within
      an hour of starting (`BSTATS_ID` is 35962).
- [ ] **GitHub.** On the first push the CI workflow goes green, both jobs (with the repo.pcx.sh token, and
      `build-without-kit`). On
      the first tag the release workflow checks the tag against the version, takes the notes from
      `CHANGELOG.md` and attaches every jar.

## Publishing

- [ ] The version in `build.gradle` and the `CHANGELOG.md` section agree.
- [ ] README and the SpigotMC page (`spigot-resource.bbcode`) describe what this release does.
- [ ] **Last, once the download exists** (the GitHub release): announce the release on api.pcx.sh
      from the pcx-api checkout, so running servers hear of it:
      `node scripts/pcx.mjs release xhomes <version> --url <release page> --notes "<one sentence>"
      --change "<changelog line>" ...` (the first release adds `--name xHomes`). Check it
      with `curl https://api.pcx.sh/v1/plugins/xhomes`. Never before the download exists: every
      running server is told within minutes.
