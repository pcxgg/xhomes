import { loadTimeoutMs, runSoak, test } from '@plugwright/runner';
import { LOAD_COMMANDS } from '../support/plugin.js';

// Soak run (plugwright test kit), run by ./gradlew :xhomes-backend:e2eSoak: the load run's bots
// and commands (/sethome, /home, /homes) for 30 minutes (-Pplugwright.soakDuration=<seconds>),
// sampled every 30 s after a full GC, ignoring the first minute. A run of 30 minutes or more with
// 20 samples judges the heap trend after GC: a steady climb (above 100 MB/hour, R² 0.5 or more,
// above zero with 95% confidence) fails it as a likely leak (the homes cache, the save queue
// or the journal growing), anything else is flat. A shorter run checks the thresholds (TPS,
// tick times, disconnects, bot deaths) and reports the trend as INCONCLUSIVE.
test('the heap does not keep growing under load', { environments: ['local', 'folia', 'spigot'], timeoutMs: loadTimeoutMs('soak') },
    async ctx => {
        await runSoak(ctx, { commands: LOAD_COMMANDS });
    });
