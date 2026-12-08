import { loadTimeoutMs, runLoad, test } from '@plugwright/runner';
import { LOAD_COMMANDS } from '../support/plugin.js';

// Load run (plugwright test kit), run by ./gradlew :xhomes-backend:e2eLoad on Paper, Folia and
// Spigot (SQLite), and by e2eLoadMysql on Paper with storage on a MariaDB (the mysql
// environment): 25 bots (-Pplugwright.loadBots), each parked on a walled platform high above
// the spawn and made invulnerable as it joins, walking, looking around, switching slots and
// running /sethome, /home and /homes for 2 minutes (-Pplugwright.loadDuration=<seconds>), while
// the PlugwrightKit helper samples tick rate, tick times (average and p95), heap and threads. It
// fails on the thresholds (at least 18 TPS, average tick under 50 ms, p95 under 100 ms, no
// disconnect, no bot death) and on any server error naming xHomes, and reports to
// build/reports/plugwright/kit/<environment>/load.md and the run's Markdown summary.
test('the bots keep the server healthy', { environments: ['local', 'folia', 'spigot', 'mysql'], timeoutMs: loadTimeoutMs('load') },
    async ctx => {
        await runLoad(ctx, { commands: LOAD_COMMANDS });
    });
