import { expect, test } from '@plugwright/runner';
import { PLATFORMS, command, run, setConfig, setPermission } from './support/plugin.js';

// The plugin starts and answers on each server, and its permissions and reload work. What the
// homes themselves do is in homes.spec.ts.

// Every server, every row of the version matrix: the platform the plugin detected must be the
// one the environment runs (server.platform, from the environment's config), whatever the
// environment is called. The storage line is checked against what the environment uses.
test('the plugin is enabled and /xh info names the platform the server runs', async ({ server }) => {
    const platform = server.platform;
    if (!platform || !(platform in PLATFORMS)) {
        throw new Error(`no platform known for this environment: ${platform}`);
    }
    const info = await run(server, 'xh info');
    await expect(info).toContain('xHomes v');
    await expect(info).toContain(` on ${PLATFORMS[platform]}`);
    await expect(info).toMatch(/Storage: (SQLite \(data\.db\)|MySQL\/MariaDB \(.+\)) \(connected\)/);
});

test('players need xhomes.info for /xh info', async ({ player, server }) => {
    await command(player, '/xh info', "You don't have permission to do that.");

    await setPermission(server, player, 'xhomes.info', true);
    await command(player, '/xh info', 'xHomes v');
});

test('the console is told that homes need a player', async ({ server }) => {
    await expect(await run(server, 'xh list')).toContain('Only a player can use this command.');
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
