import { expect, test } from '@plugwright/runner';
import { PLATFORMS, run, setConfig, setPermission } from './support/plugin.js';

// The plugin starts and answers on each server, and its permissions and reload work. What the
// homes themselves do is in homes.spec.ts.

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

test('players need xhomes.info for /xh info', async ({ player, server }) => {
    player.chat('/xh info');
    await expect(player).toHaveReceivedMessage("You don't have permission to do that.", { timeout: 10_000 });

    await setPermission(server, player, 'xhomes.info', true);
    const since = player.getMessageBufferIndex();
    player.chat('/xh info');
    await expect(player).toHaveReceivedMessage('xHomes v', { since, timeout: 10_000 });
});

test('the console is told that homes need a player', async ({ server }) => {
    await expect(await run(server, 'xh list')).toContain('Only players can use this.');
});

test('reload reports a value it cannot use and keeps running', async ({ server }) => {
    await setConfig(server, 'homes.default-limit', '-5');
    try {
        const reload = await run(server, 'xh reload');
        await expect(reload).toContain('xHomes reloaded.');
        await expect(reload).toContain('homes.default-limit: -5 is outside 0..1000, using 3');
    } finally {
        await setConfig(server, 'homes.default-limit', '3');
    }
});
