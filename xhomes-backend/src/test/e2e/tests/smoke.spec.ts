import { expect, sleep, test } from '@plugwright/runner';
import { PLATFORMS, run, runUntil, setConfig, setPermission } from './support/plugin.js';

// TEMPLATE-SAMPLE: the joins, /xh seen and the welcome-back message are the sample
// feature. Keep the enable, info, permission and reload checks; replace the rest with specs of
// your own feature.

// One test per server, so each names the platform it must report. The runner lists the other
// two as skipped in every run.
for (const [environment, platform] of Object.entries(PLATFORMS)) {
    test(`the plugin is enabled and /xh info says ${platform}`, { environments: [environment] },
        async ({ server }) => {
            const info = await run(server, 'xh info');
            await expect(info).toContain(`xHomes v`);
            await expect(info).toContain(` on ${platform}`);
            await expect(info).toContain('Storage: SQLite (data.db) (connected)');
        });
}

test('a join is recorded and /xh seen shows it', async ({ player, server }) => {
    const seen = await runUntil(server, `xh seen ${player.username}`, 'is online now');
    await expect(seen).toMatch(new RegExp(`${player.username} is online now; joined \\d+ times`));
});

test('a returning player is welcomed back with their join count', async ({ player }) => {
    await player.rejoin({ timeout: 20_000 });
    await expect(player).toHaveReceivedMessage(/Welcome back, .+! This is join number \d+\./, { timeout: 10_000 });
});

test('players need xhomes.info for /xh info', async ({ player, server }) => {
    player.chat('/xh info');
    await expect(player).toHaveReceivedMessage("You don't have permission to do that.", { timeout: 10_000 });

    await setPermission(server, player, 'xhomes.info', true);
    const since = player.getMessageBufferIndex();
    player.chat('/xh info');
    await expect(player).toHaveReceivedMessage('xHomes v', { since, timeout: 10_000 });
});

test('reload applies a changed config.yml', async ({ player, server }) => {
    await setConfig(server, 'seen.welcome-back', 'false');
    try {
        const since = player.getMessageBufferIndex();
        await player.rejoin({ timeout: 20_000 });
        // The greeting follows the join's database write (milliseconds on SQLite); give it a
        // moment to (wrongly) arrive.
        await sleep(2_000);
        await expect(player).not.toHaveReceivedMessage('Welcome back', { since });
    } finally {
        await setConfig(server, 'seen.welcome-back', 'true');
    }
});
