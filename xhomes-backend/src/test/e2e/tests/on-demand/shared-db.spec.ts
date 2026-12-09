import { expect, joinViaProxy, proxyOf, test } from '@plugwright/runner';
import type { PlayerWrapper } from '@plugwright/runner';
import { command } from '../support/plugin.js';

// Two servers on one database, run by ./gradlew :xhomes-backend:e2eSharedDb. The sharedDb
// environment (xhomes-backend/build.gradle) starts a throwaway MariaDB, two backends that both
// keep their homes in it under the same table prefix, and a plain Velocity in front of them so
// that one bot can move between the two. xHomes has no proxy module: Velocity carries no xHomes
// jar and only routes the bot. Bots land on alpha.
//   alpha  Paper 26.3, re-reads the database every hour: during a run its cache never catches
//          up by itself, so what it knows of beta's homes it learns from the database at once.
//   beta   Folia 26.3, re-reads the database every 2 seconds.
//
// What the README and the release checklist promise for this setup: a home set on one server
// counts towards the limit on the other at once, and is listed (and usable) there within the
// refresh interval; a home deleted on one is gone on the other within it.

const BETA_REFRESH_MS = 2_000;

/** Sends `line` until the reply contains `expected`, for up to a few of beta's refresh intervals. */
async function commandUntil(player: PlayerWrapper, line: string, expected: string,
                            timeoutMs = BETA_REFRESH_MS * 5): Promise<void> {
    const deadline = Date.now() + timeoutMs;
    for (;;) {
        try {
            await command(player, line, expected, 2_500);
            return;
        } catch (error) {
            if (Date.now() > deadline) {
                throw error;
            }
        }
    }
}

async function moveTo(ctx: Parameters<typeof proxyOf>[0], player: PlayerWrapper, backend: string): Promise<void> {
    const proxy = proxyOf(ctx);
    await proxy.switchServer(player, backend);
    await proxy.expectOn(player, backend);
}

test('both servers keep their homes in the shared MariaDB', { environments: ['sharedDb'] }, async ctx => {
    const proxy = proxyOf(ctx);
    for (const backend of proxy.backends) {
        const info = (await proxy.backend(backend).execute('xh info')).replace(/§[0-9a-fk-orx]/gi, '');
        await expect(info).toMatch(/Storage: MySQL\/MariaDB \(.+\) \(connected\)/);
    }
});

test('a home set on one server is listed and teleports on the other', { environments: ['sharedDb'] }, async ctx => {
    const proxy = proxyOf(ctx);
    const { player, backend } = await joinViaProxy(ctx);
    await expect(backend).toBe('alpha');

    await command(player, '/xh set a', 'Home a set. (1/3)');
    await command(player, '/xh set b', 'Home b set. (2/3)');

    await moveTo(ctx, player, 'beta');
    // Creative, so that arriving at alpha's coordinates in beta's world costs the bot nothing.
    // (player.setGameMode goes through server.execute, which is alpha's console.)
    await proxy.backend('beta').execute(`minecraft:gamemode creative ${player.username}`);
    await commandUntil(player, '/xh list', 'Your homes (2/3): a, b');
    await command(player, '/xh home a', 'Welcome to a.');
});

test('a home set on one server counts towards the limit on the other at once', { environments: ['sharedDb'] }, async ctx => {
    const { player } = await joinViaProxy(ctx);

    await command(player, '/xh set a', 'Home a set. (1/3)');
    await command(player, '/xh set b', 'Home b set. (2/3)');

    await moveTo(ctx, player, 'beta');
    await commandUntil(player, '/xh list', 'Your homes (2/3): a, b');
    await command(player, '/xh set c', 'Home c set. (3/3)');

    await moveTo(ctx, player, 'alpha');
    // Alpha's cache does not know c (it re-reads the database only every hour) ...
    await command(player, '/xh list', 'Your homes (2/3): a, b');
    // ... so the fourth home has to be refused by the database.
    await command(player, '/xh set d', 'You have 3 of 3 homes. Delete one before setting another.');
});

test('a home deleted on one server is gone on the other', { environments: ['sharedDb'] }, async ctx => {
    const { player } = await joinViaProxy(ctx);

    await command(player, '/xh set a', 'Home a set. (1/3)');
    await command(player, '/xh set b', 'Home b set. (2/3)');

    await moveTo(ctx, player, 'beta');
    await commandUntil(player, '/xh list', 'Your homes (2/3): a, b');

    await moveTo(ctx, player, 'alpha');
    await command(player, '/xh delete a', 'Home a deleted.');

    await moveTo(ctx, player, 'beta');
    await commandUntil(player, '/xh list', 'Your homes (1/3): b');
    await command(player, '/xh home a', 'You have no home called a.');
});
