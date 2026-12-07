import { expect, poll, test } from '@plugwright/runner';
import type { PlayerWrapper, ServerWrapper } from '@plugwright/runner';
import { command, run, setConfig, setPermission, suggestions } from './support/plugin.js';

// Homes on a real server: set, teleport, list, delete, the limit and a rank that raises it.
// Every test gets a bot with a name of its own, so each starts without homes.

/** Moves the bot with the server's own teleport and waits until the bot has followed. */
async function moveTo(server: ServerWrapper, player: PlayerWrapper, x: number, y: number, z: number): Promise<void> {
    await server.execute(`minecraft:tp ${player.username} ${x} ${y} ${z}`);
    await near(player, x, z, `the bot to be moved to ${x} ${z}`);
}

async function near(player: PlayerWrapper, x: number, z: number, what: string): Promise<void> {
    await poll(() => {
        const at = player.bot.entity?.position;
        return at && Math.abs(at.x - x) < 1 && Math.abs(at.z - z) < 1 ? true : undefined;
    }, {
        timeout: 15_000,
        message: () => `Timed out waiting for ${what}; the bot is at ${player.bot.entity?.position}`,
    });
}

test('a player sets a home, goes away and teleports back to it', async ({ player, server }) => {
    // Creative, so that being moved into the air costs the bot nothing.
    await player.setGameMode('creative');
    const start = player.bot.entity.position.clone();

    await command(player, '/xh set Base', 'Home base set. (1/3)');
    await moveTo(server, player, Math.floor(start.x) + 40.5, start.y + 20, Math.floor(start.z) + 40.5);

    await command(player, '/xh home base', 'Welcome to base.');
    await near(player, start.x, start.z, 'the bot to be back at its home');
});

test('the short commands /sethome and /home set a home and teleport back to it', async ({ player, server }) => {
    await player.setGameMode('creative');
    const start = player.bot.entity.position.clone();

    await command(player, '/sethome', 'Home home set. (1/3)');
    await command(player, '/sethome base', 'Home base set. (2/3)');
    await moveTo(server, player, Math.floor(start.x) + 40.5, start.y + 20, Math.floor(start.z) + 40.5);

    await command(player, '/home', 'Welcome to home.');
    await near(player, start.x, start.z, 'the bot to be back at its home');
    await command(player, '/homes', 'Your homes (2/3): base, home');
    await command(player, '/delhome base', 'Home base deleted.');
    await command(player, '/delhome', 'Usage: /delhome <name>');

    const names = await suggestions(player, '/home h');
    if (!names.includes('home')) {
        throw new Error(`/home h completed to ${JSON.stringify(names)}, without home`);
    }
});

test('reload renames a short command and removes the old name', async ({ player, server }) => {
    await setConfig(server, 'short-commands.home.name', 'gohome');
    try {
        await command(player, '/gohome', 'You have no homes yet. Set one with /sethome <name>.');
        await command(player, '/home', /Unknown/i);
    } finally {
        await setConfig(server, 'short-commands.home.name', 'home');
    }
    await command(player, '/home', 'You have no homes yet.');
});

test('without a name the default home is meant', async ({ player }) => {
    await command(player, '/xh home', 'You have no homes yet.');
    await command(player, '/xh set', 'Home home set. (1/3)');
    await command(player, '/xh home', 'Welcome to home.');
});

test('homes are listed, survive a rejoin and can be deleted', async ({ player }) => {
    await command(player, '/xh set b', 'Home b set. (1/3)');
    await command(player, '/xh set a', 'Home a set. (2/3)');

    await player.rejoin({ timeout: 20_000 });
    await command(player, '/xh list', 'Your homes (2/3): a, b');

    await command(player, '/xh delete a', 'Home a deleted.');
    await command(player, '/xh home a', 'You have no home called a.');
    await command(player, '/xh list', 'Your homes (1/3): b');
});

test('a home over the limit is refused, and moving an existing one is not', async ({ player }) => {
    await command(player, '/xh set a', 'Home a set. (1/3)');
    await command(player, '/xh set b', 'Home b set. (2/3)');
    await command(player, '/xh set c', 'Home c set. (3/3)');

    await command(player, '/xh set d', 'You have 3 of 3 homes. Delete one before setting another.');
    await command(player, '/xh set a', 'Home a moved here.');
});

test('a rank raises the limit for a player who holds its permission', async ({ player, server }) => {
    await setConfig(server, 'homes.limits.vip', '4');
    try {
        await command(player, '/xh set a', 'Home a set. (1/3)');
        await command(player, '/xh set b', 'Home b set. (2/3)');
        await command(player, '/xh set c', 'Home c set. (3/3)');
        await command(player, '/xh set d', 'You have 3 of 3 homes.');

        await setPermission(server, player, 'xhomes.limit.vip', true);
        await command(player, '/xh set d', 'Home d set. (4/4)');

        // Losing the rank keeps the homes and only stops new ones.
        await setPermission(server, player, 'xhomes.limit.vip', false);
        await command(player, '/xh list', 'Your homes (4/3): a, b, c, d');
        await command(player, '/xh delete d', 'Home d deleted.');
        await command(player, '/xh set d', 'You have 3 of 3 homes.');
    } finally {
        await setPermission(server, player, 'xhomes.limit.vip', false);
        await setConfig(server, 'homes.limits.vip', '0');
    }
});

test('a lowered default limit applies after a reload', async ({ player, server }) => {
    await setConfig(server, 'homes.default-limit', '1');
    try {
        await command(player, '/xh set a', 'Home a set. (1/1)');
        await command(player, '/xh set b', 'You have 1 of 1 homes.');
    } finally {
        await setConfig(server, 'homes.default-limit', '3');
    }
    await command(player, '/xh set b', 'Home b set. (2/3)');
    await expect(await run(server, 'xh info')).toMatch(/Homes: \d+, unsaved changes: 0/);
});

test('a name that is not usable is refused', async ({ player }) => {
    await command(player, '/xh set not/a/name', 'A home name is up to 32 letters, digits, - or _.');
    await command(player, '/xh list', 'You have no homes yet.');
});
